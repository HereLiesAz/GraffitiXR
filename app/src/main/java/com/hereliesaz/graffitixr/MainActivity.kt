// FILE: app/src/main/java/com/hereliesaz/graffitixr/MainActivity.kt
package com.hereliesaz.graffitixr

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import com.hereliesaz.graffitixr.design.help.HelpToggle
import com.hereliesaz.graffitixr.design.help.HelpCard
import com.hereliesaz.graffitixr.design.help.LocalHelp
import com.hereliesaz.graffitixr.design.help.HelpState
import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.boundsInRoot
import com.hereliesaz.graffitixr.ui.coop.linkViewSwipe
import com.hereliesaz.graffitixr.design.convey.gxrOutline
import com.hereliesaz.graffitixr.common.util.StencilTones
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import android.content.ClipData
import android.content.ClipboardManager as AndroidClipboardManager
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.hereliesaz.graffitixr.common.timelapse.TimelapseEncoders
import com.hereliesaz.graffitixr.common.timelapse.TimelapseMarker
import com.hereliesaz.graffitixr.common.util.PaintList
import com.hereliesaz.graffitixr.common.timelapse.TimelapseResult
import com.hereliesaz.graffitixr.common.timelapse.TimelapseStop
import com.hereliesaz.graffitixr.common.timelapse.createTimelapseRecorder
import kotlinx.coroutines.withContext
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import androidx.core.content.FileProvider
import java.io.File
import com.google.android.gms.common.GoogleApiAvailability
import androidx.compose.foundation.layout.windowInsetsPadding
import com.hereliesaz.graffitixr.common.model.CaptureStep
import com.hereliesaz.graffitixr.common.model.ScanPhase
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.EditorPanel
import com.hereliesaz.graffitixr.common.model.EditorUiState
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.common.model.StepPlan
import com.hereliesaz.graffitixr.common.model.linesDue
import com.hereliesaz.graffitixr.common.model.linesApply
import com.hereliesaz.graffitixr.common.model.StepSource
import com.hereliesaz.graffitixr.common.model.freezeOffered
import com.hereliesaz.graffitixr.common.model.stepLayer
import com.hereliesaz.graffitixr.common.model.stepWarningDue
import com.hereliesaz.graffitixr.common.model.stepsShowing
import com.hereliesaz.graffitixr.common.model.ArUiState
import com.hereliesaz.graffitixr.common.security.SecurityProviderManager
import com.hereliesaz.graffitixr.common.security.SecurityProviderState
import com.hereliesaz.graffitixr.design.components.TouchLockOverlay
import com.hereliesaz.graffitixr.design.components.UnlockInstructionsPopup
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.theme.Cyan
import com.hereliesaz.graffitixr.design.theme.GraffitiXRTheme
import com.hereliesaz.graffitixr.design.theme.HotPink
import com.hereliesaz.graffitixr.design.theme.NeonGreen
import com.hereliesaz.graffitixr.design.theme.NavStrings
import com.hereliesaz.graffitixr.design.theme.contrastColorFor
import com.hereliesaz.graffitixr.feature.ar.ArViewModel
import com.hereliesaz.graffitixr.common.model.CoopSessionState
import com.hereliesaz.graffitixr.common.model.CoopRole
import com.hereliesaz.graffitixr.ui.coop.CoopHostQrOverlay
import com.hereliesaz.graffitixr.ui.coop.CoopJoinQrScannerOverlay
import com.hereliesaz.graffitixr.ui.coop.CoopSpectatorBanner
import com.hereliesaz.graffitixr.ui.coop.CoopTripodView
import com.hereliesaz.graffitixr.feature.ar.DoodleCreationUi
import com.hereliesaz.graffitixr.feature.ar.CameraPreview
import com.hereliesaz.graffitixr.feature.ar.rememberCameraController
import com.hereliesaz.graffitixr.feature.ar.takePictureAsBitmap
import com.hereliesaz.graffitixr.feature.dashboard.DashboardViewModel
import com.hereliesaz.graffitixr.feature.dashboard.ProjectLibraryScreen
import com.hereliesaz.graffitixr.feature.dashboard.SaveProjectDialog
import com.hereliesaz.graffitixr.feature.dashboard.SettingsScreen
import com.hereliesaz.graffitixr.feature.dashboard.SettingsViewModel
import com.hereliesaz.graffitixr.feature.editor.EditorUi
import com.hereliesaz.graffitixr.feature.editor.EditorViewModel
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import com.hereliesaz.graffitixr.common.model.RelocDiagnostics
import com.hereliesaz.graffitixr.common.model.FusionState
import com.hereliesaz.graffitixr.common.model.RelocReject
import com.hereliesaz.graffitixr.common.model.RelocState
import com.hereliesaz.graffitixr.feature.ar.DoodleSearchHint
import com.hereliesaz.graffitixr.feature.ar.LowLightWarningPolicy
import com.hereliesaz.graffitixr.feature.ar.DoodleSearchHintMath
import com.hereliesaz.graffitixr.feature.ar.showsDoodleSearch
import com.hereliesaz.graffitixr.feature.ar.DoodleSearchPhase
import com.hereliesaz.graffitixr.feature.ar.DoodleSearchPhaseTracker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import javax.inject.Inject
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.delay
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.net.toUri
import androidx.core.content.IntentCompat
import com.hereliesaz.graffitixr.design.theme.AppStrings
import com.hereliesaz.graffitixr.design.theme.rememberAppStrings
import com.hereliesaz.graffitixr.design.theme.rememberNavStrings
import timber.log.Timber
import kotlin.math.abs

/** How often Learning reads the painted grid; the engine judges about once a second. */
private const val STEP_COVER_POLL_MS = 1_000L
private const val STROKE_POLL_MS = 400L

/** What the Learning bar says about lines: null when this screen has none to offer. */
private fun stepBarLines(state: EditorUiState, plan: StepPlan): com.hereliesaz.graffitixr.design.convey.StepBarLines? {
    val art = state.stepLineArt?.takeIf { state.stepLineBitmap === state.design?.bitmap }
    val offered = state.linesApply && plan.untouched && (art != null || !plan.lines)
    val backToLines = state.linesApply && art != null && plan.current == 0 && plan.linesOver && plan.untouched
    if (!offered && !state.linesDue) return null
    val showing = state.linesDue && art != null
    return com.hereliesaz.graffitixr.design.convey.StepBarLines(
        showing = showing,
        line = if (showing) plan.line else 0,
        count = art?.strokes?.size ?: 0,
        canBack = if (showing) plan.lineTrail.isNotEmpty() else backToLines,
    )
}

/** The paint list for a picture [widthMeters] wide on the wall; null while that is not known. */
@Composable
private fun stepBarPaint(
    state: EditorUiState,
    widthMeters: Float?,
    imperial: Boolean,
): com.hereliesaz.graffitixr.design.convey.StepPaint? {
    val bitmap = state.design?.bitmap
    if (widthMeters == null || widthMeters <= 0f || bitmap == null || state.stepShares.isEmpty() ||
        state.stepShares.size != state.stepSwatches.size
    ) return null
    val heightMeters = widthMeters * bitmap.height / bitmap.width
    val volumes = state.stepShares.map { PaintList.volume(it, widthMeters, heightMeters, imperial) }
    return com.hereliesaz.graffitixr.design.convey.StepPaint(
        amounts = volumes.map { PaintList.format(it, imperial) },
        total = androidx.compose.ui.res.stringResource(
            com.hereliesaz.graffitixr.design.R.string.steps_paint_total, PaintList.format(volumes.sum(), imperial),
        ),
        assumes = androidx.compose.ui.res.stringResource(
            if (imperial) com.hereliesaz.graffitixr.design.R.string.steps_paint_cover_imperial
            else com.hereliesaz.graffitixr.design.R.string.steps_paint_cover,
        ),
    )
}

private const val LIBRARY_ROUTE = "library"

// isExporting is only ever cleared by ArRenderer's GL-thread readback callback
// (onExportCaptured, via ArViewModel.requestExport). If onDrawFrame bails before reaching
// that readback (session null, isDestroying, SessionPausedException, session.update()
// throwing — all real ArRenderer conditions), the callback never fires and isExporting
// would stay true forever, blanking the entire on-screen UI layer with no recovery. This
// bounds that wait so a stuck export fails visibly instead of hanging the UI.
private const val EXPORT_TIMEOUT_MS = 7000L

/** How long the AR export waits, after un-soloing a stencil layer, for that to reach the screen. */
private const val SOLO_SHEET_CLEAR_MS = 300L

/** Proximity readings under this (cm) are "covered": a pocket, a jacket, the phone face-down. */
private const val PROXIMITY_NEAR_CM = 3f
/** How long the wall must stay unmatched before the loss is felt. */
private const val LOCK_LOSS_SETTLE_MS = 1500L

/** Saved-state key for a shared-in image still waiting for a project to land in. */
private const val STATE_PENDING_SHARED_IMAGE = "pending_shared_image"
private const val STATE_PENDING_SHARED_FUX = "pending_shared_fux"
private const val STATE_PENDING_GALLERY_EXPORT = "pending_gallery_export"

/**
 * Whether this process has already decided if the last open project should be restored (see
 * [ProjectRestorePolicy]). Process-wide on purpose: an activity recreation inside a live process is
 * never a reason to reopen anything.
 */
@Volatile private var projectRestoreDecided = false

/**
 * Stages of the first-run "drawing in 60 seconds" flow. Split because the two halves need different
 * things from the device: DRAW is a camera-only preview, DETECT needs AR tracking.
 */
private enum class FirstRunStage { NONE, DRAW, DETECT }

/** Persisted key for the one-shot "this device has no ARCore" explainer (ArUnavailableOverlay). */
private const val AR_UNAVAILABLE_EXPLAINER_KEY = "ar_unavailable_explainer"
/** Width the top-right "?" toggle takes; top-row HUD items end before it. */
private val HELP_TOGGLE_CLEARANCE = 48.dp
/** The "?" and its margin: a full-width item at the top starts below it. */
private val HELP_TOGGLE_HEIGHT = 56.dp

private const val DOODLE_EXPLAINER_KEY = "doodle_explainer"

@AndroidEntryPoint
/**
 * An [AppCompatActivity], not a plain ComponentActivity, because of the Language setting:
 * `AppCompatDelegate.setApplicationLocales` only reaches AppCompat activities below API 33 (on 33+
 * the platform LocaleManager applies it to any activity). As a ComponentActivity the setting did
 * nothing on API 26–32. AppCompat recreates this activity with the new locale immediately, and the
 * manifest's `autoStoreLocales` service persists the choice so a cold start comes up in it before
 * the first frame. The DataStore-backed Language setting is applied only after its first read
 * completes (`SettingsViewModel.language` is null until then), so that restored locale is never
 * overwritten by a placeholder: a cold start does not flash or recreate, and a recreate happens
 * only when the stored choice genuinely differs from the locale already in effect.
 */
class MainActivity : AppCompatActivity() {
    private companion object {
        /** MainActivity instances alive in this process (a quick relaunch can overlap a teardown). */
        val liveInstances = java.util.concurrent.atomic.AtomicInteger(0)
    }


    @Inject lateinit var slamManager: SlamManager
    @Inject lateinit var projectRepository: com.hereliesaz.graffitixr.domain.repository.ProjectRepository
    @Inject lateinit var securityProviderManager: SecurityProviderManager

    private val qrScannerLauncher = registerForActivityResult(ScanContract()) { result ->
        if (result.contents != null) {
            arViewModel.joinFromQr(result.contents)
        }
    }

    private val arViewModel: ArViewModel by viewModels()
    // Same Hilt-scoped instance the composable tree reaches via hiltViewModel() below — needed
    // here too so the physical-volume-button unlock (dispatchKeyEvent, below) can read/clear the
    // touch lock without a Compose frame in the loop.
    private val mainViewModel: MainViewModel by viewModels()
    // Likewise the instance hiltViewModel() gives the tree: the volume buttons step its stencil layers.
    private val editorViewModel: EditorViewModel by viewModels()

    var showSaveDialog by mutableStateOf(false)
    private var isSavingProject by mutableStateOf(false)
    var showSettings by mutableStateOf(false)
    /** The Stencil tool was tapped while Stencil Artist can be had free. */
    private var stencilOffer by mutableStateOf(false)

    // The permissions guide (PermissionFlow.kt): the steps still to show, and where it is.
    private var permissionSteps by mutableStateOf<List<PermissionStep>>(emptyList())
    private var permissionStepAt by mutableStateOf(0)
    private var cameraBlocked by mutableStateOf(false)
    /** Tools ▸ AR ▸ Sunlight: full brightness while working the wall. Kept across launches. */
    private var sunlight by mutableStateOf(false)
    // Bumped by the frozen lock icon: asks the unfreeze hint to show.
    var unlockHintTick by mutableStateOf(0)
    var hasCameraPermission by mutableStateOf(false)
    /** Off until started from the Tools menu; see [TimelapsePolicy] for where it may run. */
    private val timelapse by lazy {
        createTimelapseRecorder(this) { result ->
            TimelapsePolicy.message(result)?.let {
                val messages = com.hereliesaz.graffitixr.design.feedback.HudMessages
                messages.show(
                    messages.appString(it),
                    long = true,
                    error = result == TimelapseResult.Failed || result == TimelapseResult.NoSpace,
                )
            }
        }
    }
    var isExporting by mutableStateOf(false)
    // Crash report captured on the previous run (native SIGSEGV and/or JVM), shown on launch.
    var pendingCrashReport by mutableStateOf<String?>(null)
    // Interop: an image handed in via ACTION_SEND (e.g. an edited overlay returning from Graffux),
    // consumed once by the editor as the project's design. Set from the launch intent / onNewIntent.
    private var incomingSharedImage by mutableStateOf<Uri?>(null)
    // A Graffux .fux project handed in by ACTION_SEND: imported as a new project, then opened.
    private var incomingSharedFux by mutableStateOf<Uri?>(null)

    /** The user answered the crash dialog: only now are the dumps deleted. */
    private fun dismissCrashReport() {
        CrashReportFiles.discard(cacheDir)
        pendingCrashReport = null
    }

    /**
     * Copies the diagnostic report to the clipboard and offers the whole bundle to a share sheet.
     *
     * Both, not either. The report is what gets pasted into a chat and is the only part most reports
     * need; the attachments are the CSVs and the screenshots, which cannot be pasted. Doing only the
     * share sheet would mean the common case — "paste me what it says" — required picking an app,
     * finding the file and copying out of it.
     */
    private fun shareDiagnosticBundle() {
        lifecycleScope.launch {
            // Report assembly walks a 1800-sample ring and the writes touch the filesystem; neither
            // belongs on the frame the button was tapped in.
            val files = withContext(Dispatchers.IO) { arViewModel.writeDiagnosticBundle() }
            val text = withContext(Dispatchers.IO) {
                runCatching { files.first().readText() }.getOrDefault("")
            }
            // Only if there is something to copy. `getOrDefault("")` on a failed read would
            // otherwise put an empty string on the clipboard — destroying whatever the user had
            // there — while the toast below still said "Report copied".
            if (text.isNotBlank()) {
                getSystemService(AndroidClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText("GraffitiXR diagnostics", text),
                )
            }
            val uris = ArrayList<Uri>()
            for (f in files) {
                // Per-file, because one unreadable artefact must not cost the share the other
                // fifteen — and a report that arrives without its screenshots still says what
                // happened, whereas nothing arriving says nothing.
                runCatching {
                    FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", f)
                }.onSuccess { uris.add(it) }
                    .onFailure { Timber.w(it, "diagnostic bundle: skipping ${f.name}") }
            }
            val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                // Mixed markdown, CSV, JSON and PNG. Narrowing this would hide the share targets
                // that accept everything, which are the ones actually wanted here.
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_SUBJECT, "GraffitiXR diagnostics")
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            com.hereliesaz.graffitixr.design.feedback.HudMessages.show(if (text.isBlank()) "Report unreadable — ${uris.size} file(s) attached"
                else "Report copied — ${uris.size} file(s) attached", long = false)
            runCatching { startActivity(Intent.createChooser(send, "Share diagnostics")) }
                .onFailure { Timber.w(it, "no share target for diagnostics") }
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { p ->
        hasCameraPermission = p[Manifest.permission.CAMERA] ?: isGranted(Manifest.permission.CAMERA)
        if (permissionSteps.getOrNull(permissionStepAt) == PermissionStep.CAMERA) {
            if (hasCameraPermission) {
                nextPermissionStep()
            } else {
                cameraBlocked = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
            }
        }
    }

    private fun startPermissionFlow() {
        permissionSteps = PermissionFlowPolicy.pending(
            cameraGranted = isGranted(Manifest.permission.CAMERA),
            locationGranted = isGranted(Manifest.permission.ACCESS_FINE_LOCATION),
            googleUnasked = CloudAnchorConsent.of(applicationContext).state.value == CloudAnchorConsent.State.UNASKED,
        )
        permissionStepAt = 0
        cameraBlocked = false
        if (permissionSteps.isEmpty()) PermissionFlowStore(this).done = true
    }

    private fun nextPermissionStep() {
        permissionStepAt++
        if (permissionStepAt >= permissionSteps.size) {
            permissionSteps = emptyList()
            permissionStepAt = 0
            PermissionFlowStore(this).done = true
        }
    }

    // Location is its own step of the permissions guide, never bundled into the camera request. The AR
    // session's tracker deferred its start for lack of permission; a grant starts it.
    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            com.hereliesaz.graffitixr.common.LocationTracker.onPermissionsChanged()
            if (permissionSteps.getOrNull(permissionStepAt) == PermissionStep.LOCATION) nextPermissionStep()
        }

    // Gallery export on API 26-28: a MediaStore insert into the shared Pictures collection needs
    // WRITE_EXTERNAL_STORAGE there (declared with maxSdkVersion=28); from API 29 the app owns the
    // rows it inserts and nothing is asked. The export waits here until the answer is in.
    //
    // The waiting export is a saveable VALUE (GalleryExportRequest), not a closure: the activity can
    // be recreated while the system dialog is up, and a lambda over the old composition would be
    // lost silently. It is saved in onSaveInstanceState; after a grant the composition that is
    // current THEN runs the matching action (galleryExportToRun).
    private var pendingGalleryExport: GalleryExportRequest? = null
    private var galleryExportToRun by mutableStateOf<GalleryExportRequest?>(null)
    private val galleryPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = pendingGalleryExport
            pendingGalleryExport = null
            when (val outcome = GalleryExportPolicy.onPermissionResult(pending, granted)) {
                is GalleryPermissionOutcome.Run -> galleryExportToRun = outcome.request
                GalleryPermissionOutcome.Fail -> com.hereliesaz.graffitixr.design.feedback.HudMessages.show(getString(DesignR.string.export_failed_permission), long = true)
            }
        }

    /** Runs [export] now, or - after the storage permission it needs on API 26-28 is granted - via [galleryExportToRun]. */
    private fun withGalleryWritePermission(request: GalleryExportRequest, export: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            isGranted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        ) {
            export()
        } else {
            pendingGalleryExport = request
            galleryPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (SharedImageIntentPolicy.shouldConsume(isRestoredInstance = false, launchFlags = intent.flags)) {
            incomingImageUri(intent)?.let { incomingSharedImage = it }
            incomingFuxUri(intent)?.let { incomingSharedFux = it }
        }
        markShareHandled(intent)
    }

    /**
     * Strips the share payload from [intent] once it has been read, so nothing that re-reads
     * `getIntent()` later can apply the same image a second time.
     */
    private fun markShareHandled(intent: Intent?) {
        if (intent == null ||
            (incomingImageUri(intent) == null && incomingFuxUri(intent) == null)) return
        intent.removeExtra(Intent.EXTRA_STREAM)
        intent.data = null
        intent.action = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // A share still waiting for a project survives recreation (locale switch, process death)
        // through saved state — the launch intent is NOT re-read on restore (see onCreate).
        incomingSharedImage?.let { outState.putParcelable(STATE_PENDING_SHARED_IMAGE, it) }
        incomingSharedFux?.let { outState.putParcelable(STATE_PENDING_SHARED_FUX, it) }
        // An export waiting on the storage-permission dialog survives recreation as a plain value.
        pendingGalleryExport?.let { outState.putString(STATE_PENDING_GALLERY_EXPORT, it.name) }
    }

    /**
     * Extracts a single image [Uri] from an inbound share intent, or null if this launch isn't one.
     * Handles ACTION_SEND (EXTRA_STREAM) only, the one image filter the manifest declares; anything
     * without an image MIME type is ignored. The sender grants read permission on the Uri, so the
     * editor's ContentResolver load succeeds.
     */
    /** Receive a Graffux `.fux` project (a zip of project.json and its layer PNGs) through the content-URI share contract. */
    private fun incomingFuxUri(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "application/vnd.hereliesaz.fux+zip") return null
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return null
        return uri.takeIf {
            it.scheme == android.content.ContentResolver.SCHEME_CONTENT &&
                !SharedImageIntentPolicy.isOwnProvider(it.authority, packageName)
        }
    }

    private fun incomingImageUri(intent: Intent?): Uri? {
        if (intent == null || intent.type?.startsWith("image/") != true) return null
        if (intent.action != Intent.ACTION_SEND) return null
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return null
        // This activity is exported: only content:// from another app's provider. A file:// path or
        // a uri on our own FileProvider would have us load our own private files on a stranger's say.
        if (uri.scheme != android.content.ContentResolver.SCHEME_CONTENT) return null
        if (SharedImageIntentPolicy.isOwnProvider(uri.authority, packageName)) return null
        return uri
    }

    // Trace ▸ Freeze's touch lock (mainUiState.isTouchLocked) used to fall to a 4-tap gesture to
    // undo — easy to trigger by accident with a resting hand, the exact thing the lock exists to
    // prevent. The physical volume rocker can't be brushed by paper or a palm the way the glass
    // can, so unlock needs a deliberate Up-Down-Up-Down press on it (see [VolumeButtons], which also
    // has Down step through stencil layers). Intercepted here (not a Compose key modifier) because
    // volume keys reach dispatchKeyEvent before anything else gets a look, locked or not.
    private val volumeButtons = VolumeButtons()
    /** Set from composition: the Library or Settings is in front, so no artwork is being painted. */
    private var awayFromArtwork = true
    private var volumeDownTaken = false
    private var volumeUpTaken = false

    /** The open stencil's layer count where Down should step through them, otherwise 0. */
    private fun steppableLayers(): Int {
        val state = editorViewModel.uiState.value
        val design = state.design ?: return 0
        // Learning owns the layers while it shows: they are its coats.
        if (awayFromArtwork || state.stepsShowing || mainViewModel.uiState.value.isCapturingDoodle) return 0
        val stage = com.hereliesaz.graffitixr.common.model.StageRules.stageFor(
            state.editorMode, true, state.modeAdjustments[EditorMode.AR]?.isTransformLocked == true,
        )
        return if (paintsFromLayers(state.editorMode, stage)) design.stencilSheets.size else 0
    }

    private fun stepStencilLayer(count: Int) {
        val next = nextLayer(editorViewModel.uiState.value.selectedStencilSheet, count)
        editorViewModel.onSelectStencilSheet(next)
        com.hereliesaz.graffitixr.design.feedback.HudMessages.status(
            if (next == null) getString(DesignR.string.stencil_all_layers)
            else getString(DesignR.string.stencil_layer_position, next + 1, count),
        )
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        if (!up && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val count = steppableLayers()
            val press = volumeButtons.press(
                up, android.os.SystemClock.uptimeMillis(),
                locked = mainViewModel.uiState.value.isTouchLocked, layers = count > 0,
            )
            if (press.buzz) window.decorView.buzz(good = true)
            if (press.nextLayer) stepStencilLayer(count)
            if (press.unlock) mainViewModel.setTouchLocked(false)
            if (up) volumeUpTaken = press.consumed else volumeDownTaken = press.consumed
        }
        // The repeats and the release go where their press went.
        return if (if (up) volumeUpTaken else volumeDownTaken) true else super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        liveInstances.incrementAndGet()

        // Interop: capture an image handed in by ACTION_SEND on this cold start (consumed in setContent).
        // Only on a genuinely new launch: on recreation (rotation is handled in place, but a locale
        // switch or process restore recreates) and on a relaunch from Recents the intent is the SAME
        // one already applied, and reading it again added the shared image as a second layer. A
        // share still pending at recreation comes back from saved state instead.
        incomingSharedImage = if (
            SharedImageIntentPolicy.shouldConsume(savedInstanceState != null, intent?.flags ?: 0)
        ) {
            incomingImageUri(intent)
        } else {
            savedInstanceState?.let {
                androidx.core.os.BundleCompat.getParcelable(it, STATE_PENDING_SHARED_IMAGE, Uri::class.java)
            }
        }
        incomingSharedFux = if (
            SharedImageIntentPolicy.shouldConsume(savedInstanceState != null, intent?.flags ?: 0)
        ) {
            incomingFuxUri(intent)
        } else {
            savedInstanceState?.let {
                androidx.core.os.BundleCompat.getParcelable(it, STATE_PENDING_SHARED_FUX, Uri::class.java)
            }
        }
        markShareHandled(intent)
        pendingGalleryExport = GalleryExportRequest.fromSavedName(
            savedInstanceState?.getString(STATE_PENDING_GALLERY_EXPORT),
        )

        hasCameraPermission = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        sunlight = getSharedPreferences("graffitixr_ui", MODE_PRIVATE).getBoolean("sunlight", false)

        // Surface any crash captured on the previous run: native backtrace (signal handler) and/or
        // the JVM CrashReporter dump. Kept until the dialog is answered (CrashReportFiles).
        pendingCrashReport = CrashReportFiles.load(cacheDir)

        securityProviderManager.installAsync(this)
        slamManager.ensureInitialized()

        lifecycleScope.launch {
            securityProviderManager.securityProviderState.collect { state ->
                if (state is SecurityProviderState.RecoverableError) {
                    GoogleApiAvailability.getInstance().getErrorDialog(this@MainActivity, state.errorCode, 9000)?.show()
                }
            }
        }

        // Newer build for this install source (Play or GitHub), checked once per launch.
        val appContext = applicationContext
        mainViewModel.checkForUpdateOnce { UpdateChecker.check(appContext) }

        setContent {
            GraffitiXRTheme {
                val help = remember { HelpState() }
                com.hereliesaz.graffitixr.design.components.ProvideUiTurn {
                CompositionLocalProvider(LocalHelp provides help) {
                // Measured: the chrome grows with its rows, and fixed offsets put the shutter and Cancel under it.
                var chromeHeight by remember { mutableStateOf(0.dp) }
                // The top HUD stack's measured height (layer bar included): what else sits at the top starts below it.
                var hudStackHeight by remember { mutableStateOf(0.dp) }
                // What the overlays measure of each other, so that none is drawn over another: the bottom stack,
                // and the help card while one is up.
                var hudBottomHeight by remember { mutableStateOf(0.dp) }
                var hudHelpHeight by remember { mutableStateOf(0.dp) }
                val uiTurn = com.hereliesaz.graffitixr.design.components.LocalUiTurn.current
                // Transient messages (formerly platform Toasts), drawn in the brand's HUD style.
                com.hereliesaz.graffitixr.design.feedback.HudMessageHost(bottomClearance = chromeHeight, stackClearance = hudBottomHeight)
                val pendingUpdate by mainViewModel.pendingUpdate.collectAsState()
                pendingUpdate?.let { offer ->
                    com.hereliesaz.graffitixr.design.components.GxrDialog(
                        confirmHelp = HelpTopic.WEB_LINK,
                        title = stringResource(DesignR.string.update_title),
                        confirmLabel = stringResource(
                            if (offer is UpdateOffer.Play) DesignR.string.update_go_play else DesignR.string.update_go_github
                        ),
                        onConfirm = {
                            UpdateChecker.open(this@MainActivity, offer)
                            mainViewModel.dismissUpdate()
                        },
                        dismissLabel = stringResource(DesignR.string.update_later),
                        onDismiss = { mainViewModel.dismissUpdate() },
                    ) {
                        com.hereliesaz.graffitixr.design.components.GxrDialogText(
                            when (offer) {
                                UpdateOffer.Play -> stringResource(DesignR.string.update_body_play)
                                is UpdateOffer.GitHub -> stringResource(DesignR.string.update_body_github, offer.versionLabel)
                            }
                        )
                    }
                }
                pendingCrashReport?.let { report ->
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    com.hereliesaz.graffitixr.design.components.GxrDialog(
                        confirmHelp = HelpTopic.TARGET_DIAGNOSTICS,
                        title = stringResource(DesignR.string.crash_title),
                        confirmLabel = stringResource(if (BuildConfig.DEBUG) DesignR.string.crash_copy else DesignR.string.crash_share),
                        onConfirm = {
                            if (BuildConfig.DEBUG) {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(report))
                            } else {
                                // The user decides where the report goes (mail, chat): nothing is
                                // uploaded on their behalf.
                                val send = Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_SUBJECT, "GraffitiXR crash report")
                                    .putExtra(Intent.EXTRA_TEXT, report)
                                runCatching { startActivity(Intent.createChooser(send, null)) }
                                dismissCrashReport()
                            }
                        },
                        dismissLabel = stringResource(DesignR.string.crash_dismiss),
                        onDismiss = { dismissCrashReport() },
                    ) {
                        if (BuildConfig.DEBUG) {
                            // Developers get the raw report; release users a sentence and a choice.
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(
                                    report,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    modifier = Modifier.verticalScroll(rememberScrollState())
                                )
                            }
                        } else {
                            com.hereliesaz.graffitixr.design.components.GxrDialogText(stringResource(DesignR.string.crash_body))
                        }
                    }
                }
                val navController = rememberNavController()
                val currentBackStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = currentBackStackEntry?.destination?.route
                // Treat the brief pre-first-composition window (currentRoute == null) as
                // "library visible" so the editor doesn't flash before AzNavHost mounts.
                val showLibrary = currentRoute == null || currentRoute == LIBRARY_ROUTE
                // "Not now" lasts for this visit to the library, through any dialog opened over it.
                var nagDismissed by remember { mutableStateOf(false) }
                LaunchedEffect(showLibrary) { if (!showLibrary) nagDismissed = false }
                androidx.compose.runtime.SideEffect { awayFromArtwork = showLibrary || showSettings }

                // mainViewModel is the Activity-level field above (by viewModels()) — same Hilt
                // ViewModelStore as hiltViewModel() would resolve to here, so no separate lookup.
                val editorViewModel: EditorViewModel = hiltViewModel()
                val dashboardViewModel: DashboardViewModel = hiltViewModel()
                val settingsViewModel: SettingsViewModel = hiltViewModel()
                val cameraController = rememberCameraController()
                // Scope for suspending export captures (Overlay's ImageCapture.takePictureAsBitmap).
                // Bound to the composable so it cancels with the screen if the user backs out
                // mid-capture; the editor's own coroutines handle everything after the capture.
                val exportDispatchScope = rememberCoroutineScope()

                var cameraUri by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }


                val editorUiState by editorViewModel.uiState.collectAsState()
                // After process death the NavController restores the editor route, but the open
                // project lived only in memory. Reopen the one the user was in; if it can't be
                // loaded, the editor would have nothing behind it, so go to the library.
                //
                // Decided ONCE per process, on the first route the controller reports (see
                // ProjectRestorePolicy): process death is the only case this exists for. It used to
                // fire on any later transition to a non-library route with no project, so closing or
                // deleting a project (stored id still being forgotten) could reopen it. The flag is
                // process-wide, not remembered: activity recreation must not re-run the decision.
                LaunchedEffect(currentRoute) {
                    when (
                        ProjectRestorePolicy.decide(
                            alreadyDecided = projectRestoreDecided,
                            route = currentRoute,
                            libraryRoute = LIBRARY_ROUTE,
                            openProjectId = editorViewModel.uiState.value.projectId,
                        )
                    ) {
                        ProjectRestorePolicy.Decision.WAIT -> Unit
                        ProjectRestorePolicy.Decision.SKIP -> projectRestoreDecided = true
                        ProjectRestorePolicy.Decision.RESTORE -> {
                            projectRestoreDecided = true
                            if (!editorViewModel.restoreLastOpenProject()) {
                                navController.replaceWith(LIBRARY_ROUTE)
                            }
                        }
                    }
                }
                val mainUiState by mainViewModel.uiState.collectAsState()
                val arUiState by arViewModel.uiState.collectAsState()
                val crashReportingConsent by settingsViewModel.crashReportingConsent.collectAsState()
                val crashReportToken by settingsViewModel.crashReportToken.collectAsState()
                // Time-lapse: the Activity holds the recorder; this decides where it may run.
                val timelapseMode by remember {
                    timelapse.state.map { if (it.recording) it.tag else null }.distinctUntilChanged()
                }.collectAsState(initial = null)
                val timelapseEncoder by produceState(false) {
                    value = withContext(Dispatchers.Default) { TimelapseEncoders.isAvailable }
                }
                val timelapseOffered = !showLibrary && TimelapsePolicy.isOffered(
                    mode = editorUiState.editorMode,
                    encoderAvailable = timelapseEncoder,
                    cameraPermission = hasCameraPermission,
                    arCoreAvailabilityResolved = arUiState.isArCoreAvailabilityResolved,
                    arCoreAvailable = arUiState.isArCoreAvailable,
                    tripodView = arUiState.coopRole == CoopRole.GUEST && arUiState.tripodView,
                )
                LaunchedEffect(timelapseMode, editorUiState.editorMode, timelapseOffered) {
                    if (TimelapsePolicy.shouldStop(timelapseMode, editorUiState.editorMode, timelapseOffered)) {
                        timelapse.stop(TimelapseStop.MODE_CHANGE)
                    }
                }
                val startTimelapse: () -> Unit = {
                    timelapse.start(editorViewModel.uiState.value.editorMode.name)
                }
                val coopState = arUiState.coopSessionState
                // Saveable: a pending Join survives the activity being recreated during the tutorial.
                var showJoinScanner by rememberSaveable { mutableStateOf(false) }
                var showStencilLayers by rememberSaveable { mutableStateOf(false) }
                // Standalone overlay ↔ host: its status/actions render in onscreen (AzNavRail safe
                // zones). The rail's Target action opens the shared capture flow directly.
                val standaloneUiHost = remember { com.hereliesaz.graffitixr.feature.ar.StandaloneOverlayUiHost() }
                val hostQr by arViewModel.hostQrPayload.collectAsState()
                val arCoreInstallNeeded by arViewModel.arCoreInstallNeeded.collectAsState()
                LaunchedEffect(arCoreInstallNeeded) {
                    if (arCoreInstallNeeded) {
                        com.hereliesaz.graffitixr.feature.ar.ArAvailabilityChecker.requestInstall(this@MainActivity)
                        arViewModel.onArCoreInstallPrompted()
                    }
                }
                val dashboardUiState by dashboardViewModel.uiState.collectAsState()
                // null until the stored value has actually been read (see SettingsViewModel.language).
                val storedLanguage by settingsViewModel.language.collectAsState()
                val language = storedLanguage ?: com.hereliesaz.graffitixr.common.model.AppLanguage.SYSTEM

                // Apply the locale only once the stored choice is known. Before that the locale
                // AppCompat restored from `autoStoreLocales` is already in effect; pushing a
                // placeholder here would clear it and recreate the activity twice. After the load,
                // setApplicationLocales is a no-op unless the stored choice differs from the
                // current one (the Settings dialog changed it).
                LaunchedEffect(storedLanguage) {
                    val loaded = storedLanguage ?: return@LaunchedEffect
                    val appLocales = LocaleListCompat.forLanguageTags(loaded.code)
                    if (AppCompatDelegate.getApplicationLocales() != appLocales) {
                        AppCompatDelegate.setApplicationLocales(appLocales)
                    }
                }

                // Interop: an image shared in via ACTION_SEND (e.g. an edited overlay returning from
                // Graffux) becomes the project's design, consumed once.
                //
                // Gated on a loaded project: onAddLayer requires a projectId to save the artifact
                // under, and on a cold start via ACTION_SEND there is none yet (the library screen is
                // still up). Firing regardless dropped the shared image with a misleading "Invalid
                // image format or missing project" toast — the whole advertised share-in flow failed
                // on exactly the launch path it exists for. Hold the Uri until the user opens or
                // creates a project, then add it.
                val sharedImage = incomingSharedImage
                val projectIdForShare = editorUiState.projectId
                // Also held while frozen: adding it raises the replace prompt, which would take the
                // touches Freeze exists to refuse. It lands on unlock.
                val shareFrozen = mainUiState.isTouchLocked
                LaunchedEffect(sharedImage, projectIdForShare, shareFrozen) {
                    if (sharedImage != null && projectIdForShare != null && !shareFrozen) {
                        editorViewModel.onAddLayer(sharedImage)
                        incomingSharedImage = null
                    }
                }
                // Tell the user why the shared image hasn't appeared yet, once, rather than leaving
                // them on the library screen wondering whether the share worked. (`context` proper is
                // declared further down this composable, so capture the local here.)
                val shareToastContext = LocalContext.current
                // A .fux needs no open project: it is one, so it is imported and opened. Held while frozen
                // too: opening it would swap the traced artwork out from under the artist.
                val sharedFux = incomingSharedFux
                LaunchedEffect(sharedFux, shareFrozen) {
                    if (SharedProjectPolicy.shouldImport(sharedFux != null, shareFrozen) && sharedFux != null) {
                        if (arUiState.coopRole == CoopRole.GUEST) arViewModel.leaveSession()
                        val open = SharedProjectPolicy.openAfterImport(editorViewModel.uiState.value.projectId)
                        dashboardViewModel.importProject(sharedFux, openAfter = open) {
                            if (!open) com.hereliesaz.graffitixr.design.feedback.HudMessages.show(shareToastContext.getString(DesignR.string.shared_project_imported), long = true)
                        }
                        incomingSharedFux = null
                    }
                }
                val sharePending = sharedImage != null && projectIdForShare == null
                LaunchedEffect(sharePending) {
                    if (sharePending) {
                        com.hereliesaz.graffitixr.design.feedback.HudMessages.show(shareToastContext.getString(DesignR.string.shared_image_pick_project), long = true)
                    }
                }

                val currentTempCapture = arUiState.tempCaptureBitmap
                val currentCaptureStep = mainUiState.captureStep
                val isWaitingForTap = mainUiState.isWaitingForTap

                LaunchedEffect(currentTempCapture, currentCaptureStep, isWaitingForTap) {
                    if (currentTempCapture != null) {
                        val tapPath = currentCaptureStep == CaptureStep.NONE && isWaitingForTap
                        // Depth-off (single-capture) target creation back-projects onto an ARCore wall
                        // plane, so it needs one. Gate BEFORE the review step: if the tap landed on no
                        // tracked surface, discard the frame and let the artist re-aim/re-tap, rather
                        // than letting them erase marks on a capture we'd reject at confirm.
                        // (The plane no longer has to be green — see the hit-test in ArRenderer.)
                        // STANDALONE has no ARCore planes: its geometry comes from the photosphere
                        // placement bound at capture, so the wall-plane gate never applies there.
                        val depthOff = arUiState.doodleDepthBuffer == null
                        val plane = arUiState.doodleCaptureWallPlane
                        val onWall = plane != null && plane.size >= 6
                        val isStandalone = arUiState.sphereSlamRuntimeStatus.mode ==
                            com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.STANDALONE
                        if (tapPath && depthOff && !onWall && !isStandalone) {
                            arViewModel.appendDiag("Target capture discarded: no ARCore wall plane at tap")
                            arViewModel.clearCaptureForRetry()
                            mainViewModel.notifyDoodleNotOnWall()
                        } else if (tapPath) {
                            mainViewModel.setCaptureStep(CaptureStep.REVIEW)
                        } else if (currentCaptureStep == CaptureStep.CAPTURE) {
                            mainViewModel.setCaptureStep(CaptureStep.REVIEW)
                        }
                    }
                }

                // A clean-wall photo was just taken: keep it with the project, then let the AR side drop it.
                val pendingCleanWall = arUiState.cleanWallBitmap
                LaunchedEffect(pendingCleanWall) {
                    if (pendingCleanWall != null) {
                        mainViewModel.saveCleanWallPhoto(
                            pendingCleanWall,
                            // The bare-wall shot is also the Mockup background, when there is none yet.
                            onSavedUri = { editorViewModel.useAsBackgroundIfNone(it) },
                        ) { saved -> arViewModel.onCleanWallPhotoPersisted(saved) }
                    }
                }

                LaunchedEffect(dashboardUiState.showNewProjectDialog) {
                    if (dashboardUiState.showNewProjectDialog) showSettings = false
                }
                LaunchedEffect(dashboardUiState.projectErrorMessage) {
                    dashboardUiState.projectErrorMessage?.let {
                        com.hereliesaz.graffitixr.design.feedback.HudMessages.show(it, long = true)
                        dashboardViewModel.dismissProjectError()
                    }
                }
                LaunchedEffect(navController) {
                    // NavController exists one composition before AzNavHost installs its graph.
                    // Waiting for the first back-stack entry prevents cold-start events from
                    // navigating during that gap ("Navigation graph has not been set").
                    navController.currentBackStackEntryFlow.first()
                    dashboardViewModel.navigationEvents.collect { destination ->
                        when (destination) {
                            "project_library" -> navController.replaceWith(LIBRARY_ROUTE)
                            "settings" -> showSettings = true
                            // Fired only after openProject's load actually succeeds — see the comment
                            // at the ProjectLibraryScreen call site. A failed load never reaches here,
                            // so the editor is never entered without a real loaded project.
                            DashboardViewModel.DESTINATION_EDITOR -> {
                                showSettings = false
                                // A project locked to the wall is being painted: straight back to Paint.
                                navController.replaceWith(
                                    openingRoute(
                                        projectRepository.currentProject.value,
                                        standaloneAr = arUiState.isArCoreAvailabilityResolved &&
                                            !arUiState.isArCoreAvailable,
                                    )
                                )
                            }
                        }
                    }
                }

                LaunchedEffect(navController) {
                    navController.currentBackStackEntryFlow.collect { entry ->
                        val route = entry.destination.route
                        if (route != null) {
                            runCatching { EditorMode.valueOf(route) }.getOrNull()?.let { mode ->
                                if (editorUiState.editorMode != mode) editorViewModel.setEditorMode(mode)
                            }
                        }
                    }
                }

                BackHandler(enabled = showSettings) { showSettings = false }
                BackHandler(enabled = mainUiState.isCapturingDoodle) {
                    mainViewModel.cancelTapMode()
                    arViewModel.clearTapHighlights()
                }
                var backAskedAt by remember { mutableStateOf(0L) }
                // Intentionally does NOT unlock. The Up-Down-Up-Down volume sequence above exists
                // because touch lock must survive an accidental brush of the screen — a gesture-nav
                // edge swipe (or a hardware Back button) is exactly as easy to trigger by accident as
                // that touch, so letting it fall through to the default "finish/pop" behavior would
                // reopen the same failure mode from a different input path. This handler only exists
                // to consume the event so it can't do that; deliberate unlock stays volume-key only.
                BackHandler(enabled = mainUiState.isTouchLocked) {}
                // Every navigation replaces the current destination (replaceWith), so the Library is never
                // under an editor mode and System Back would finish the Activity from the editor. Route
                // back to the Library instead. The one-deep stack also keeps NavHost's own Back handler,
                // which registers after these and would win over them, switched off.
                BackHandler(
                    enabled = !showLibrary && !showSettings &&
                        !mainUiState.isCapturingDoodle && !mainUiState.isTouchLocked
                ) {
                    // Where an edge drag pulls the curtain, the same swipe is system Back, and leaving
                    // closes the AR session: one Back asks, a second one leaves.
                    val ar = editorUiState.modeAdjustments[EditorMode.AR]
                    val stage = com.hereliesaz.graffitixr.common.model.StageRules.stageFor(
                        editorUiState.editorMode, editorUiState.design != null, ar?.isTransformLocked == true,
                    )
                    val now = android.os.SystemClock.uptimeMillis()
                    if (hasCurtainGesture(editorUiState.editorMode, stage) && !confirmsSecondPress(backAskedAt, now)) {
                        backAskedAt = now
                        com.hereliesaz.graffitixr.design.feedback.HudMessages.show(getString(DesignR.string.back_again_hint), long = false)
                    } else {
                        navController.replaceWith(LIBRARY_ROUTE)
                    }
                }

                // The permissions guide, once per install; Settings reopens it.
                LaunchedEffect(Unit) {
                    if (!PermissionFlowStore(this@MainActivity).done) startPermissionFlow()
                }
                val permissionStep = permissionSteps.getOrNull(permissionStepAt)
                // Back from the system settings page with the camera allowed.
                LaunchedEffect(hasCameraPermission, permissionStep) {
                    if (permissionStep == PermissionStep.CAMERA && hasCameraPermission) nextPermissionStep()
                }
                val permissionRequestedAtLeastOnce = permissionStep == null
                if (permissionStep != null) {
                    PermissionStepDialog(
                        step = permissionStep,
                        number = permissionStepAt + 1,
                        count = permissionSteps.size,
                        blocked = permissionStep == PermissionStep.CAMERA && cameraBlocked,
                        onAllow = {
                            when (permissionStep) {
                                PermissionStep.CAMERA -> if (cameraBlocked) {
                                    startActivity(
                                        Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.fromParts("package", packageName, null),
                                        ),
                                    )
                                } else {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                                }
                                // Both: on API 31+ a FINE request without COARSE is ignored outright.
                                PermissionStep.LOCATION -> locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    ),
                                )
                                PermissionStep.GOOGLE -> {
                                    CloudAnchorConsent.of(applicationContext).set(true)
                                    nextPermissionStep()
                                }
                            }
                        },
                        onSkip = {
                            if (permissionStep == PermissionStep.GOOGLE) {
                                CloudAnchorConsent.of(applicationContext).set(false)
                            }
                            nextPermissionStep()
                        },
                    )
                }

                // Geotagging: a target capture records where it was taken (CaptureEnvironment.location)
                // when location is granted.
                LaunchedEffect(mainUiState.isCapturingDoodle, editorUiState.editorMode) {
                    if (mainUiState.isCapturingDoodle && editorUiState.editorMode == EditorMode.AR) {
                        arViewModel.requestCaptureLocationFix()
                    }
                }

                LaunchedEffect(hasCameraPermission) {
                    arViewModel.setCameraPermission(hasCameraPermission)
                }

                // ARCore is optional. A restored AR route stays in AR mode; MainScreen selects the
                // CameraX + SphereSLAM standalone backend when ARCore is unavailable.

                LaunchedEffect(arViewModel, editorViewModel) {
                    // Also flushes, in order, any spectator ops that arrived before this effect ran.
                    arViewModel.setSpectatorOpHandler { op -> editorViewModel.receiveSpectatorOp(op) }
                }
                // Freeze holds Link edits (both directions) until unlock.
                LaunchedEffect(mainUiState.isTouchLocked) { editorViewModel.setFrozen(mainUiState.isTouchLocked) }
                // Co-op v4, host side: a connected guest's edits land on the authoritative project.
                LaunchedEffect(arViewModel, editorViewModel) {
                    arViewModel.setGuestOpHandler { op ->
                        // Hosting picks standalone exactly when ARCore is unavailable (ArViewModel.startHosting).
                        editorViewModel.applyGuestOp(op, hostedArStandalone = !arViewModel.uiState.value.isArCoreAvailable)
                    }
                }

                // The "Open" rail item can create+open a project (async DB write) and launch the picker
                // in the same tap. If the user picks before projectId propagates, onAddLayer would
                // silently no-op — so stash the URI and add it once the project id is live (mirrors the
                // firstRunPendingUri pattern below).
                var pendingOverlayUri by rememberSaveable { mutableStateOf<Uri?>(null) }
                // The stash is only meant for the project that tap is creating. It is dropped when that
                // creation fails (error surfaced below) and when the user goes back to the library,
                // where a different project could be opened and would otherwise receive the image. A
                // value restored after process death lands in the library first and is dropped too.
                val projectCreationFailed = dashboardUiState.projectErrorMessage != null
                LaunchedEffect(showLibrary, projectCreationFailed) {
                    if (showLibrary || projectCreationFailed) pendingOverlayUri = null
                }
                val overlayImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null) {
                        if (editorUiState.projectId == null) {
                            // A pick that lands after the user already left for the library has no
                            // project to belong to.
                            if (!showLibrary) pendingOverlayUri = uri
                        } else editorViewModel.onAddLayer(uri)
                    }
                }
                LaunchedEffect(pendingOverlayUri, editorUiState.projectId) {
                    val uri = pendingOverlayUri
                    if (uri != null && editorUiState.projectId != null) {
                        editorViewModel.onAddLayer(uri)
                        pendingOverlayUri = null
                    }
                }
                // Every mode needs an image, so a new project opens the picker as soon as it exists.
                // No instructions: the system photo picker is its own screen and nothing can be drawn
                // above it.
                var pickImageForNewProject by rememberSaveable { mutableStateOf(false) }
                var chromeCaptureHint by remember { mutableStateOf(false) }
                // New project: the photo is chosen first, with no name screen in front of it. Once a photo is picked a
                // small popup asks for the name, hinting the photo's own file name. Cancelling the picker cancels the
                // new project. The pick waits until Save has created the project and it is live (the effect below),
                // so it can never land on a project that was open before.
                var newProjectPhoto by remember { mutableStateOf<android.net.Uri?>(null) }
                var newProjectNameHint by remember { mutableStateOf<String?>(null) }
                var createdProjectPhoto by remember { mutableStateOf<android.net.Uri?>(null) }
                val newProjectPhotoContext = LocalContext.current
                val newProjectPhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri == null) {
                        dashboardViewModel.dismissNewProjectDialog()
                    } else {
                        newProjectNameHint = imageDisplayName(newProjectPhotoContext, uri)
                        newProjectPhoto = uri
                    }
                }
                LaunchedEffect(dashboardUiState.showNewProjectDialog) {
                    if (dashboardUiState.showNewProjectDialog) {
                        newProjectPhoto = null
                        newProjectNameHint = null
                        newProjectPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                }
                LaunchedEffect(
                    pickImageForNewProject,
                    dashboardUiState.isCreatingProject,
                    editorUiState.projectId,
                    dashboardUiState.projectErrorMessage,
                ) {
                    if (!pickImageForNewProject || dashboardUiState.isCreatingProject) return@LaunchedEffect
                    if (dashboardUiState.projectErrorMessage != null) {
                        pickImageForNewProject = false
                    } else if (editorUiState.projectId != null &&
                        editorUiState.projectId == dashboardUiState.currentProjectId
                    ) {
                        pickImageForNewProject = false
                        val chosen = createdProjectPhoto
                        createdProjectPhoto = null
                        if (chosen != null) editorViewModel.onAddLayer(chosen)
                        else overlayImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                }
                val backgroundImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    uri?.let { editorViewModel.setBackgroundImage(it) }
                }
                // Asked, not assumed: a Mockup photo as the blank-wall reference changes what the painted-area check
                // later compares against, so it is only offered, and only while no blank-wall photo exists.
                var askWallPhotoAsCleanWall by remember { mutableStateOf(false) }
                val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
                    if (success) {
                        cameraUri?.let { editorViewModel.setBackgroundImage(it.toUri()) }
                        if (!arUiState.hasCleanWall) askWallPhotoAsCleanWall = true
                    }
                }
                if (askWallPhotoAsCleanWall) {
                    com.hereliesaz.graffitixr.design.components.GxrDialog(
                        confirmHelp = HelpTopic.CHOOSE,
                        title = stringResource(DesignR.string.wall_photo_clean_title),
                        confirmLabel = stringResource(DesignR.string.wall_photo_clean_yes),
                        onConfirm = {
                            // From the photo's file: the editor may still be decoding it into the background.
                            cameraUri?.let { mainViewModel.saveCleanWallPhoto(it.toUri()) }
                            askWallPhotoAsCleanWall = false
                        },
                        dismissLabel = stringResource(DesignR.string.wall_photo_clean_no),
                        onDismiss = { askWallPhotoAsCleanWall = false },
                    ) {
                        com.hereliesaz.graffitixr.design.components.GxrDialogText(stringResource(DesignR.string.wall_photo_clean_text))
                    }
                }
                // Mockup with no background: use the project's wall photo for it.
                LaunchedEffect(editorUiState.editorMode, editorUiState.projectId) {
                    if (editorUiState.editorMode == EditorMode.MOCKUP) editorViewModel.useWallPhotoAsBackgroundIfNone()
                }

                // --- First-run "drawing in 60 seconds" onboarding coordinator ---
                // Two explicit stages, because they need different things from the device:
                //
                //   DRAW    show the scribble over a live camera-only preview while the user marks
                //           the wall. No artwork renderer, no plane, no anchor — never show the marks
                //           over the selected image, even when its project opens or the route changes.
                //   DETECT  now that marks exist, point the camera at them and let the doodle
                //           builder latch on. Completion means "detected", not "held still long
                //           enough".
                //
                // Strictly contained: gated behind the tutorial key + ARCore availability + camera
                // permission. If any condition fails it's a complete no-op and normal library startup
                // is byte-for-byte unchanged. The key is marked complete on detection landing (the
                // intended path) and equally on every way out of the flow — the explainer dialog's
                // dismiss and "Not now", and the DRAW stage's "Skip" — so declining doesn't re-offer
                // the walkthrough on a later cold launch. It does not mean "the user has a doodle."
                val firstRunDoodleKey = "first_run_ar_doodle"
                val firstRunCompletedTutorials by mainViewModel.completedTutorials.collectAsState()
                // rememberSaveable so a process/config event mid-flow doesn't reset the stage and
                // re-trigger the gate.
                var firstRunStage by rememberSaveable { mutableStateOf(FirstRunStage.NONE) }
                // Latches true once the gate has fired this session (whether the user picks or cancels),
                // so a later key change can't re-fire it and spawn a duplicate project. Not persisted —
                // a fresh launch re-offers onboarding until it's actually completed.
                var firstRunTriggered by rememberSaveable { mutableStateOf(false) }
                // Set on a successful pick; the effect below sets it as the design once the project id exists.
                var firstRunPendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
                // The picked image, kept after the effect below has applied it as the design (it nulls
                // firstRunPendingUri), so the scribble can be shaped to it.
                var firstRunImageUri by rememberSaveable { mutableStateOf<Uri?>(null) }
                // Saved, so rotating the phone mid-draw gives back the same scribble.
                val firstRunScribbleSeed = rememberSaveable { kotlin.random.Random.nextLong() }
                // Artwork supplies layout geometry only; its bitmap never reaches the DRAW screen.
                // While loading, show the camera without marks. An unreadable image uses a square layout.
                val firstRunDraw by produceState<com.hereliesaz.graffitixr.onboarding.Scribble?>(
                    initialValue = null, firstRunImageUri, firstRunScribbleSeed,
                ) {
                    val picked = firstRunImageUri
                    value = if (picked == null) null else {
                        val subject = runCatching {
                            com.hereliesaz.graffitixr.onboarding.loadFirstRunSubject(this@MainActivity, picked)
                        }.getOrNull()
                        com.hereliesaz.graffitixr.onboarding.ScribbleGenerator.generate(
                            kotlin.random.Random(firstRunScribbleSeed), aspect = subject?.aspect ?: 1f,
                            subject = subject?.mask,
                        )
                    }
                }
                // DRAW temporarily unmounts the NavHost. After a configuration recreation its graph may
                // not exist yet, so wait for the host to return before navigating on Drawn or Skip.
                var firstRunArNavigationPending by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(firstRunArNavigationPending, navController) {
                    if (firstRunArNavigationPending) {
                        navController.currentBackStackEntryFlow.first()
                        navController.replaceWith(EditorMode.AR.name)
                        firstRunArNavigationPending = false
                    }
                }
                // Gates firstRunImagePicker behind a one-or-two-sentence explainer so a brand-new user
                // doesn't get an unexplained OS photo picker as their very first thing on launch. The
                // "Not now" action marks the tutorial complete (same mechanism as every other exit from
                // this flow), so declining doesn't re-ambush the user on the next cold launch.
                var showFirstRunPhotoExplainer by rememberSaveable { mutableStateOf(false) }
                // The no-ARCore explainer (ArUnavailableOverlay). Local flag so it closes the instant
                // it is dismissed, without waiting for the persisted key to round-trip the DataStore.
                var arUnavailableExplainerDismissed by rememberSaveable { mutableStateOf(false) }
                val completedTutorialsLoaded by mainViewModel.completedTutorialsLoaded.collectAsState()
                // True while the no-ARCore explainer is due. Computed here (not only where it is drawn) so
                // the AzNavRail guidance graph can stay quiet while it, or the first-run walkthrough, is up:
                // one tutorial surface at a time.
                val arUnavailableExplainerPending = !arUnavailableExplainerDismissed &&
                    completedTutorialsLoaded &&
                    arUiState.isArCoreAvailabilityResolved &&
                    !arUiState.isArCoreAvailable &&
                    arUiState.arCoreEnabled &&
                    AR_UNAVAILABLE_EXPLAINER_KEY !in firstRunCompletedTutorials

                val firstRunImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null) {
                        // Create the project only now (on a real pick) so cancelling leaves no stray
                        // untitled project. The design is set by the effect below once the project id
                        // has propagated — onAddLayer no-ops on a null projectId, so we can't add here.
                        dashboardViewModel.createAndOpenProject()
                        firstRunPendingUri = uri
                        firstRunImageUri = uri
                        // Straight to DRAW; AR is not entered until the marks exist.
                        firstRunStage = FirstRunStage.DRAW
                    }
                    // Cancel: firstRunTriggered stays true, so the gate won't re-fire this session; the
                    // user lands on the library. No project was created.
                }

                // Set the picked image as the design once the auto-created project's id is live (avoids
                // the create-vs-add race where onAddLayer, which applies it as the project's single
                // design, would silently drop the image on a null projectId).
                LaunchedEffect(firstRunPendingUri, editorUiState.projectId) {
                    val uri = firstRunPendingUri
                    if (uri != null && editorUiState.projectId != null) {
                        editorViewModel.onAddLayer(uri)
                        firstRunPendingUri = null
                    }
                }

                // The explainer is a full-screen opaque sheet (GxrDialog), so one left up while the editor opens
                // hides the picture entirely: a black Picture stage with the tone tray floating over it. It only
                // belongs to the library; leaving the library (e.g. New project created while ARCore availability
                // or the camera permission was still resolving) retires it without marking the tutorial complete.
                LaunchedEffect(showLibrary, showFirstRunPhotoExplainer) {
                    if (showFirstRunPhotoExplainer && !showLibrary) showFirstRunPhotoExplainer = false
                }
                LaunchedEffect(
                    arUiState.isArCoreAvailabilityResolved, firstRunCompletedTutorials, hasCameraPermission, currentRoute,
                    dashboardUiState.showNewProjectDialog, dashboardUiState.isCreatingProject, pickImageForNewProject,
                ) {
                    // A new project is already being made by hand: never interrupt it with the first-run offer.
                    if (dashboardUiState.showNewProjectDialog || dashboardUiState.isCreatingProject || pickImageForNewProject) {
                        return@LaunchedEffect
                    }
                    if (!firstRunTriggered &&
                        firstRunDoodleKey !in firstRunCompletedTutorials &&
                        arUiState.isArCoreAvailabilityResolved &&
                        arUiState.isArCoreAvailable &&
                        hasCameraPermission &&
                        currentRoute == LIBRARY_ROUTE
                    ) {
                        firstRunTriggered = true
                        showFirstRunPhotoExplainer = true
                    }
                }

                // Detection only runs in DETECT: the AR VM's capture/doodle loop needs the camera,
                // so it must not start while the user is still drawing.
                LaunchedEffect(firstRunStage) {
                    arViewModel.setDoodlePhase(firstRunStage == FirstRunStage.DETECT)
                }

                // Detected: the doodle latched onto the drawn marks, so the artwork is ready to
                // place. Tune it to the wall we just measured and never show onboarding again.
                // The walkthrough's scribble was practice: say so, or say it could not be read.
                var practiceRead by rememberSaveable { mutableStateOf<Boolean?>(null) }
                LaunchedEffect(arUiState.doodleLocked) {
                    if (firstRunStage == FirstRunStage.DETECT && arUiState.doodleLocked) {
                        firstRunStage = FirstRunStage.NONE
                        practiceRead = arUiState.doodleRead
                        editorViewModel.autoTuneActiveLayer(arUiState.doodleWallStats)
                        mainViewModel.markTutorialCompletePersistent(firstRunDoodleKey)
                    }
                }

                val strings = rememberAppStrings()
                val navStrings = strings.nav

                val context = LocalContext.current
                val canvasBg = editorUiState.canvasBackground

                val navItemColor = remember(canvasBg) { contrastColorFor(canvasBg) }


                // The design's size on the wall in metres, published by the ARCore renderer. Dropped with
                // the project and on leaving AR, which builds a new renderer.
                var designSizeMeters by remember(editorUiState.projectId, editorUiState.editorMode) {
                    mutableStateOf<Pair<Float, Float>?>(null)
                }
                // The Tools sheet over the stage chrome (StageChromeHost).
                var toolsOpen by rememberSaveable { mutableStateOf(false) }
                // Where the stencil layer bar ends, for the Link swipe to start below it.
                var layerBarBottomPx by remember { mutableStateOf(0f) }
                var layerBarShown by remember { mutableStateOf(false) }
                val linkSwipeEnabled = arUiState.coopRole == CoopRole.GUEST && arUiState.linkContributeEnabled &&
                    !showLibrary && !showSettings && !showJoinScanner && !showSaveDialog &&
                    !mainUiState.isTouchLocked && !mainUiState.isCapturingDoodle
                Box(
                    Modifier.fillMaxSize().linkViewSwipe(
                        enabled = linkSwipeEnabled,
                        topInset = { if (layerBarShown) layerBarBottomPx else 0f },
                        onSwipe = { arViewModel.toggleTripodView() },
                    ),
                ) {

                    // The Export rail action, run now or - on API 26-28 - after the storage permission
                    // grant (see withGalleryWritePermission / galleryExportToRun).
                    val performRailExport: () -> Unit = {
                        // Mode-aware dispatch of the Export rail button. The spec is
                        // "screenshot of the mode's content minus the rail/settings" — nothing
                        // here touches the Compose window, so no UI overlays leak in:
                        //   - AR: ArRenderer already reads its GL framebuffer (camera + wall
                        //     overlay quad). skipLayerComposite=true because the layers are
                        //     already baked into the readback as the wall quad.
                        //   - Overlay: CameraX ImageCapture yields the sensor still; the
                        //     editor composites layers on top at screen positions.
                        //   - Mockup / Trace / Design: no camera capture, editor composites
                        //     against per-mode background (backgroundBitmap / transparent).
                        when (editorUiState.editorMode) {
                            EditorMode.AR -> {
                                isExporting = true
                                // The AR export is what the screen shows, and an export holds every
                                // visible stencil layer: show them all for the capture, then go back.
                                val soloSheet = editorViewModel.uiState.value.selectedStencilSheet
                                fun restoreSoloSheet() {
                                    if (soloSheet != null) editorViewModel.onSelectStencilSheet(soloSheet)
                                }
                                if (soloSheet != null) editorViewModel.onSelectStencilSheet(null)
                                // Guards against onExportCaptured never firing (see
                                // EXPORT_TIMEOUT_MS doc above) — cancelled below the moment the
                                // readback callback or the "not requested" fallback runs, so it
                                // never double-fires against a completed/failed export.
                                val timeoutJob = exportDispatchScope.launch {
                                    kotlinx.coroutines.delay(EXPORT_TIMEOUT_MS)
                                    if (isExporting) {
                                        isExporting = false
                                        restoreSoloSheet()
                                        com.hereliesaz.graffitixr.design.feedback.HudMessages.show(com.hereliesaz.graffitixr.design.feedback.HudMessages.appString(com.hereliesaz.graffitixr.design.R.string.msg_export_timeout), long = false)
                                    }
                                }
                                exportDispatchScope.launch {
                                // Lets the renderer draw the frame with every layer before it is read.
                                if (soloSheet != null || editorViewModel.uiState.value.stepLayer != null) {
                                    kotlinx.coroutines.delay(SOLO_SHEET_CLEAR_MS)
                                }
                                val requested = arViewModel.requestExport { bmp ->
                                    // The timeout job may have already fired and completed
                                    // (isExporting=false, "timed out" toast shown) before this
                                    // late readback lands — cancel() on a job that already ran
                                    // to completion is a no-op, so check isCompleted explicitly
                                    // and drop the stale callback rather than exporting twice /
                                    // reporting success after a failure the user already saw.
                                    if (timeoutJob.isCompleted) {
                                        return@requestExport
                                    }
                                    timeoutJob.cancel()
                                    isExporting = false
                                    restoreSoloSheet()
                                    editorViewModel.exportImage(backgroundBitmap = bmp, skipLayerComposite = true)
                                }
                                if (!requested) {
                                    // No renderer attached (e.g. AR mode without camera
                                    // permission), so there is no framebuffer to read back.
                                    // Do NOT fall back to a layers-only export: in AR the
                                    // placement lives in AR space (modeAdjustments[AR]), which
                                    // the flat composite would misapply and then report as a
                                    // successful export. Say why nothing was exported instead.
                                    timeoutJob.cancel()
                                    isExporting = false
                                    restoreSoloSheet()
                                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(context.getString(DesignR.string.export_ar_unavailable), long = true)
                                }
                                }
                            }
                            EditorMode.OVERLAY -> {
                                exportDispatchScope.launch {
                                    try {
                                        val bmp = cameraController.takePictureAsBitmap(context)
                                        editorViewModel.exportImage(backgroundBitmap = bmp)
                                    } catch (t: Throwable) {
                                        // Fall back to a layers-only export so the user
                                        // still gets something rather than a silent failure.
                                        android.util.Log.w("MainActivity", "Overlay capture failed; exporting layers only", t)
                                        editorViewModel.exportImage()
                                    }
                                }
                            }
                            else -> editorViewModel.exportImage()
                        }
                    }

                    // Registered UNCONDITIONALLY. This used to be gated on an isRailVisible built from
                    // hideUiForCapture / isTouchLocked / isCapturingDoodle / showSettings /
                    // isExporting, which emptied the rail outright in those states. The app icon stays
                    // on screen regardless, so tapping it to bring the rail back did nothing — and
                    // some of those states are reached FROM the rail (Trace ▸ Freeze locks touch;
                    // Target starts a capture), so the button that got you in was the same button that
                    // vanished. Whether items are on screen is AzNavRail's fold state, driven by the
                    // user tapping the icon; it is not app state's call to gate registration on — the
                    // one deliberate exception is the auto-retract below (in `background { }`), which
                    // folds it (not empties it) and only on entering Freeze.
                    //
                    // Nothing needed those gates for correctness. hideUiForCapture is dead state (no
                    // code ever sets it). Export never screenshots the Compose window — AR reads its GL
                    // framebuffer, Overlay uses ImageCapture, the rest composite in the editor — so the
                    // rail cannot leak into a capture. showLibrary is still honoured inside
                    // ConfigureRailItems: that is a different navigation destination with its own UI,
                    // not a state the user is stuck in.
                    val tools = buildTools { ConfigureRailItems(
                        mainViewModel, editorViewModel, arViewModel, dashboardViewModel, context,
                        overlayImagePicker, backgroundImagePicker, editorUiState, arUiState, strings,
                        navItemColor = navItemColor,
                        showLibrary = showLibrary,
                        coopState = coopState,
                        isTouchLocked = mainUiState.isTouchLocked,
                        isWaitingForTap = mainUiState.isWaitingForTap,
                        isCapturingDoodle = mainUiState.isCapturingDoodle,
                        isConfirmingDoodle = mainUiState.isConfirmingDoodle,
                        savedDoodle = backendHasDoodle(
                            arUiState, mainUiState.hasArCoreDoodle, mainUiState.hasSphereSlamTarget,
                        ),
                        isOverlayGyroActive = mainUiState.isOverlayGyroActive,
                        onShowJoinScanner = { showJoinScanner = true },
                        onManageStencilLayers = { showStencilLayers = true },
                        onWallPhoto = {
                            if (hasCameraPermission) {
                                val tmpFile = File(context.cacheDir, "wall_camera_${System.currentTimeMillis()}.jpg")
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tmpFile)
                                cameraUri = uri.toString()
                                takePictureLauncher.launch(uri)
                            } else {
                                permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                            }
                        },
                        onLoadRequested = { navController.replaceWith(LIBRARY_ROUTE) },
                        onExportRequested = {
                            withGalleryWritePermission(GalleryExportRequest.RAIL_EXPORT, performRailExport)
                        },
                        timelapseOffered = timelapseOffered,
                        timelapseRecording = timelapseMode != null,
                        onToggleTimelapse = {
                            if (timelapse.state.value.recording) {
                                timelapse.stop(TimelapseStop.USER)
                            } else {
                                withGalleryWritePermission(GalleryExportRequest.TIMELAPSE, startTimelapse)
                            }
                        },
                    ) }

                    run {
                        // Trace ▸ Freeze locks touch so a resting hand tracing on paper can't smear
                        // the layers — the same moment the rail is most in the way and least
                        // reachable (the off-hand is pinning paper down, not free to tap the icon).
                        // Fold it away for them. This is the one deliberate exception to the "fold
                        // state is the user's call, not app state's" rule below: unfreezing does NOT
                        // re-expand it, so a manual re-fold elsewhere in the session is respected.
                        // An export that waited on the API 26-28 storage dialog (possibly across an
                        // activity recreation) runs here, in the composition that is current when the
                        // grant arrives.
                        LaunchedEffect(galleryExportToRun) {
                            val request = galleryExportToRun ?: return@LaunchedEffect
                            galleryExportToRun = null
                            when (request) {
                                GalleryExportRequest.RAIL_EXPORT -> performRailExport()
                                GalleryExportRequest.TIMELAPSE -> startTimelapse()
                            }
                        }

                        // DRAW owns the background regardless of navigation mode or project state.
                        // The editor canvas/AR renderer must not be mounted underneath the scribble.
                        if (firstRunStage == FirstRunStage.DRAW) {
                            if (hasCameraPermission) {
                                CameraPreview(
                                    controller = cameraController,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        } else {
                            MainScreen(
                                bottomClearance = chromeHeight,
                                topClearance = maxOf(HELP_TOGGLE_HEIGHT, hudStackHeight),
                                uiState = editorUiState,
                                arUiState = arUiState,
                                isTouchLocked = mainUiState.isTouchLocked,
                                isCameraActive = !showLibrary,
                                isWaitingForTap = mainUiState.isWaitingForTap,
                                mainUiState = mainUiState,
                                mainViewModel = mainViewModel,
                                editorViewModel = editorViewModel,
                                arViewModel = arViewModel,
                                slamManager = slamManager,
                                hasCameraPermission = hasCameraPermission,
                                cameraController = cameraController,
                                timelapse = timelapse.takeIf {
                                    timelapseMode == editorUiState.editorMode.name
                                },
                                // Was omitted, so MainScreen always saw the parameter default (false) and
                                // the flag was inert everywhere it is read. Wiring it makes the rail and
                                // the loading/segmentation overlays actually step aside for an export, as
                                // the export contract describes. (Suppressing the renderer's perception
                                // layers is handled inside ArViewModel.requestExport, which doesn't have
                                // to wait for a recomposition to reach the GL thread.)
                                isExporting = isExporting,
                                // The detect stage still needs the renderer's tap-free auto-anchor, but the
                                // scribble is no longer projected onto the wall — it was drawn there.
                                doodleDetectActive = firstRunStage == FirstRunStage.DETECT,
                                standaloneUiHost = standaloneUiHost,
                                onDesignSize = { designSizeMeters = it },
                            )
                        }

                    }

                    Box(Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)) onscreen@{
                        if (isExporting) return@onscreen
                        // The stage chrome measures itself down to the screen edge; this layer already stops at the
                        // navigation bar, so only the rest of the chrome is left to clear.
                        val aboveChrome = (chromeHeight - androidx.compose.foundation.layout.WindowInsets.navigationBars
                            .asPaddingValues().calculateBottomPadding()).coerceAtLeast(0.dp)

                        // DRAW owns the onscreen layer even while the layout is loading or camera
                        // permission is missing. Do not fall through to the library/editor overlays.
                        if (firstRunStage == FirstRunStage.DRAW) {
                            com.hereliesaz.graffitixr.onboarding.ScribbleDrawScreen(
                                scribble = if (hasCameraPermission) firstRunDraw else null,
                                title = stringResource(DesignR.string.first_run_draw_title),
                                hint = stringResource(DesignR.string.first_run_draw_hint),
                                doneLabel = stringResource(DesignR.string.first_run_draw_done),
                                skipLabel = stringResource(DesignR.string.first_run_draw_skip),
                                onDrawn = {
                                    firstRunStage = FirstRunStage.DETECT
                                    firstRunArNavigationPending = true
                                },
                                onSkip = {
                                    firstRunStage = FirstRunStage.NONE
                                    mainViewModel.markTutorialCompletePersistent(firstRunDoodleKey)
                                    firstRunArNavigationPending = true
                                },
                            )
                            if (!hasCameraPermission) {
                                com.hereliesaz.graffitixr.design.components.SidewaysLayer {
                                    CameraPermissionDeniedBanner(
                                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp, start = HELP_TOGGLE_CLEARANCE, end = HELP_TOGGLE_CLEARANCE),
                                    )
                                }
                            }
                            return@onscreen
                        }

                        // Single source of truth for the auto-fired-overlay modal gate. The rule
                        // is that auto overlays (onboarding, AR-unavailable explainer) must
                        // early-return on EVERY modal, not just one — collapsing the repeated
                        // boolean chains here prevents a future overlay from forgetting one.
                        val anyModalActive = showLibrary || showSettings || isExporting ||
                            mainUiState.isCapturingDoodle || showSaveDialog || pendingCrashReport != null ||
                            dashboardUiState.showNewProjectDialog || permissionSteps.isNotEmpty()

                        // The wall's close-ups are being learned ("Learning the wall up close: 17 of 49"). Per
                        // AzNavRail's host layout (its upstream documentation, "Layout Layers"),
                        // app UI belongs in `onscreen { }`, which the host pads to the safe zones and the
                        // rail; a `background()` layer is the camera feed and sits beneath the whole onscreen
                        // book. Top-centre keeps it clear of the artwork and the knobs, and narrow enough
                        // (150 dp) to fit between the logo/readout and the status pill. Display-only.
                        // Standalone (no-ARCore) tracking status and its actions — Copy Diagnostics,
                        // Recapture / New Target, the sweep hint — published by the overlay. Hidden
                        // while a confirmed target is still saving, so no second capture can start.
                        // An imported stencil's layer row is the top row of the screen; what else sits at
                        // the top starts below it.
                        val layerSheets = editorUiState.design?.stencilSheets.orEmpty()
                        var layerBarHeightPx by remember { mutableStateOf(0) }
                        val topBarAllowed = !showLibrary && !showSettings &&
                            !mainUiState.isTouchLocked && !mainUiState.isCapturingDoodle
                        // Learning owns the top row while it shows: the sheets are its coats.
                        val showStepBar = editorUiState.stepsShowing && editorUiState.stepSwatches.isNotEmpty() &&
                            // Nothing of the painting shows while the sketch is being prepared.
                            !editorUiState.stepLinesPending &&
                            topBarAllowed
                        val showLayerBar = layerSheets.isNotEmpty() && !editorUiState.stepsShowing && topBarAllowed
                        // Below the top HUD, and never under the "?".
                        val underHud = maxOf(HELP_TOGGLE_HEIGHT, hudStackHeight)
                        val layerBarHeight =
                            if (showLayerBar || showStepBar) with(LocalDensity.current) { layerBarHeightPx.toDp() + 8.dp } else 0.dp

                        androidx.compose.runtime.SideEffect { layerBarShown = showLayerBar || showStepBar }
                        // The part of the screen its own bars leave free, which the overlay stacks share.
                        val hudArea = Modifier.padding(
                            top = if (uiTurn == 0) layerBarHeight else maxOf(HELP_TOGGLE_HEIGHT, layerBarHeight),
                            bottom = aboveChrome,
                        )

                        if (
                            editorUiState.editorMode == EditorMode.AR && !anyModalActive &&
                            !mainUiState.isConfirmingDoodle
                        ) {
                            Box(Modifier.fillMaxSize().padding(top = maxOf(layerBarHeight, underHud))) {
                                com.hereliesaz.graffitixr.feature.ar.StandaloneOverlayUi(standaloneUiHost)
                            }
                        }

                        // The reactive guidance overlay (statuses, edges, per-mode goals declared in
                        // ConfigureGuidance) is rendered automatically by AzHostActivityLayout; nothing
                        // needs to be mounted here.

                        // One-shot explainer for a device without ARCore (shown once, ever, in the
                        // editor — never over the library or any other modal; see anyModalActive).
                        // ARCore absence is NOT an "AR unavailable" condition: the standalone
                        // SphereSLAM target-capture UI appears inside AR mode instead. The copy
                        // (onboarding_ar_unavailable) therefore says what AR will do on this device
                        // instead of claiming it can't run. Gated on the user having "Use ARCore" on,
                        // so it never speaks to someone who chose the standalone path themselves, and
                        // on the persisted set having actually loaded so a returning user is not
                        // shown it for the frame before their dismissal is read.
                        if (
                            !anyModalActive &&
                            firstRunStage == FirstRunStage.NONE &&
                            !showFirstRunPhotoExplainer &&
                            arUnavailableExplainerPending
                        ) {
                            com.hereliesaz.graffitixr.design.components.SidewaysLayer {
                                Box(Modifier.fillMaxSize().padding(bottom = aboveChrome)) { com.hereliesaz.graffitixr.onboarding.ArUnavailableOverlay(
                                    lines = stringArrayResource(DesignR.array.onboarding_ar_unavailable).toList(),
                                    advanceLabel = strings.common.next,
                                    dismissLabel = strings.common.done,
                                    onDismiss = {
                                        arUnavailableExplainerDismissed = true
                                        mainViewModel.markTutorialCompletePersistent(AR_UNAVAILABLE_EXPLAINER_KEY)
                                    },
                                ) }
                            }
                        }

                        // First-run photo explainer: shown once, before the OS photo picker ever
                        // appears, so a brand-new user isn't ambushed by an unexplained system dialog.
                        // "Not now" marks the tutorial complete via the same persistent mechanism used
                        // everywhere else in this flow, so declining doesn't re-offer the picker on
                        // every subsequent cold launch.
                        if (showFirstRunPhotoExplainer && showLibrary && !showSettings) {
                            com.hereliesaz.graffitixr.design.components.GxrDialog(
                                confirmHelp = HelpTopic.OPEN,
                                title = stringResource(DesignR.string.first_run_photo_title),
                                confirmLabel = stringResource(DesignR.string.first_run_choose_photo),
                                onConfirm = {
                                    showFirstRunPhotoExplainer = false
                                    firstRunImagePicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                dismissLabel = stringResource(DesignR.string.first_run_not_now),
                                onDismiss = {
                                    showFirstRunPhotoExplainer = false
                                    mainViewModel.markTutorialCompletePersistent(firstRunDoodleKey)
                                },
                            ) {
                                com.hereliesaz.graffitixr.design.components.GxrDialogText(stringResource(DesignR.string.first_run_photo_text))
                            }
                        }

                        // First-run DETECT coaching — over the AR camera feed while we look for the
                        // marks the user just drew.
                        if (firstRunStage == FirstRunStage.DETECT &&
                            !showSettings &&
                            editorUiState.editorMode == EditorMode.AR
                        ) {
                            com.hereliesaz.graffitixr.design.components.SidewaysLayer {
                                com.hereliesaz.graffitixr.onboarding.FirstRunOnboardingOverlay(
                                    isArReady = arUiState.isArReady,
                                    planeDetected = arUiState.planeDetected,
                                    title = stringResource(DesignR.string.first_run_detect_title),
                                    movementHint = arUiState.scanHint ?: stringResource(DesignR.string.first_run_detect_movement_hint),
                                )
                            }
                        }

                        var fullSize by remember { mutableStateOf(IntSize.Zero) }

                        // Touch is blocked once, by TouchLockOverlay below (core/design's Overlays.kt)
                        // — it already consumes every touch while locked (fillMaxSize + zIndex(100f) +
                        // its own consuming pointerInput), so this Box does not need — and used to
                        // duplicate — a second, independent recognizer. Unlock itself no longer lives
                        // here at all: it's the volume-button sequence in dispatchKeyEvent above.
                        Box(Modifier
                            .fillMaxSize()
                            .onSizeChanged { fullSize = it }
                        ) {
                            androidx.navigation.compose.NavHost(navController = navController, startDestination = LIBRARY_ROUTE) {
                                composable(LIBRARY_ROUTE) {
                                    val dashboardState by dashboardViewModel.uiState.collectAsState()
                                    LaunchedEffect(Unit) { dashboardViewModel.loadAvailableProjects() }
                                    com.hereliesaz.graffitixr.design.components.TurnedWhole {
                                    ProjectLibraryScreen(
                                        projects = dashboardState.availableProjects,
                                        onLoadProject = { project ->
                                            // Switching projects ends any active guest co-op session
                                            // so host ops can't keep mutating the newly-opened project.
                                            if (arUiState.coopRole == CoopRole.GUEST) arViewModel.leaveSession()
                                            // Navigation itself is NOT triggered here: it used to fire
                                            // unconditionally right after dispatching the load, so a
                                            // failed/missing project still carried the UI into the
                                            // editor. openProject now only navigates (via
                                            // dashboardNavigation below) once the load actually
                                            // succeeds, and cancels any still-in-flight load from a
                                            // previous tap so two rapid taps on different cards can't
                                            // race — only the most recently tapped project can win.
                                            dashboardViewModel.openProject(project)
                                        },
                                        onDeleteProject = { dashboardViewModel.deleteProject(it) },
                                        onNewProject = {
                                            if (arUiState.coopRole == CoopRole.GUEST) arViewModel.leaveSession()
                                            dashboardViewModel.onNewProjectTriggered()
                                        },
                                        onImportProject = { uri ->
                                            // The import opens its project: a guest's session ends
                                            // first, or the host's edits would land on it.
                                            if (arUiState.coopRole == CoopRole.GUEST) arViewModel.leaveSession()
                                            dashboardViewModel.importProject(uri)
                                        },
                                        onExportDamaged = { id, uri ->
                                            dashboardViewModel.exportDamagedProject(id, uri) { saved ->
                                                com.hereliesaz.graffitixr.design.feedback.HudMessages.show(
                                                    getString(
                                                        if (saved) com.hereliesaz.graffitixr.design.R.string.lib_save_damaged_done
                                                        else com.hereliesaz.graffitixr.design.R.string.lib_save_damaged_failed
                                                    ),
                                                    long = true,
                                                    error = !saved,
                                                )
                                            }
                                        },
                                        strings = strings,
                                        isLoading = dashboardState.isLoading,
                                        importErrorMessage = dashboardState.importErrorMessage,
                                        onDismissImportError = { dashboardViewModel.dismissImportError() },
                                        onOpenSettings = { showSettings = true }
                                    )
                                    }
                                }
                                composable(EditorMode.AR.name) {
                                    EditorOverlay(editorViewModel, mainUiState, strings, underHud)
                                }
                                composable(EditorMode.OVERLAY.name) {
                                    // Rendering lives in MainScreen; only the editing overlay draws
                                    // in the nav route (matches DESIGN below).
                                    EditorOverlay(editorViewModel, mainUiState, strings, underHud)
                                }
                                composable(EditorMode.MOCKUP.name) {
                                    EditorOverlay(editorViewModel, mainUiState, strings, underHud)
                                }
                                composable(EditorMode.TRACE.name) {
                                    EditorOverlay(editorViewModel, mainUiState, strings, underHud)
                                }
                                composable(EditorMode.DESIGN.name) {
                                    // The design canvas is a background component (AzNavRail
                                    // `background` layer, rendered full-screen behind the rail by
                                    // MainScreen). Onscreen content here is only the editing overlay.
                                    EditorOverlay(editorViewModel, mainUiState, strings, underHud)
                                }
                            }

                            if (mainUiState.isTouchLocked) {
                                var showUnlockInstructions by remember(mainUiState.isTouchLocked) { mutableStateOf(true) }
                                // Bumped on every finger-down; three within 1.5 s count as rapid touching.
                                val lockScope = rememberCoroutineScope()
                                var fadeJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                                var fadeTarget by remember { mutableStateOf<Float?>(null) }
                                // The image goes off screen (the arrow's cue): the curtain resets and the chosen opacity is
                                // remembered. Turned back, the artwork fades in to that opacity from full.
                                // The same test the direction arrow uses for "the image is off screen".
                                val artworkOffscreen = isArtworkOffscreen(
                                    editorUiState, arUiState, fullSize,
                                    if (editorUiState.editorMode != EditorMode.DESIGN) {
                                        editorUiState.modeAdjustments[editorUiState.editorMode] ?: ModeAdjustment()
                                    } else ModeAdjustment(),
                                )
                                LaunchedEffect(artworkOffscreen) {
                                    if (artworkOffscreen) {
                                        editorViewModel.onPaintCurtainChanged(com.hereliesaz.graffitixr.common.gesture.Curtain.NONE)
                                        if (fadeTarget == null) {
                                            fadeTarget = editorViewModel.uiState.value.let { it.modeAdjustments[it.editorMode]?.opacity } ?: 1f
                                        }
                                        fadeJob?.cancel(); fadeJob = null
                                    } else {
                                        val target = fadeTarget ?: return@LaunchedEffect
                                        fadeJob = lockScope.launch {
                                            val fade = androidx.compose.animation.core.Animatable(1f)
                                            fade.animateTo(target, androidx.compose.animation.core.tween(600)) {
                                                // Restoring what the user had: no undo step.
                                                editorViewModel.onPlacementOpacityChanged(value)
                                            }
                                            fadeTarget = null
                                        }
                                    }
                                }
                                var touchTimes by remember(mainUiState.isTouchLocked) { mutableStateOf(listOf<Long>()) }
                                var hintNonce by remember(mainUiState.isTouchLocked) { mutableStateOf(0) }
                                LaunchedEffect(unlockHintTick) {
                                    if (unlockHintTick > 0) { showUnlockInstructions = true; hintNonce++ }
                                }
                                LaunchedEffect(hintNonce) {
                                    kotlinx.coroutines.delay(3000)
                                    showUnlockInstructions = false
                                }
                                TouchLockOverlay(
                                    isLocked = true,
                                    // A lightbox is worked over by a hand on paper: nothing gets through there.
                                    gestures = editorUiState.editorMode != EditorMode.TRACE,
                                    curtain = { editorViewModel.uiState.value.paintCurtain },
                                    opacity = { editorViewModel.uiState.value.let { it.modeAdjustments[it.editorMode]?.opacity } ?: 1f },
                                    onCurtain = { editorViewModel.onPaintCurtainChanged(it) },
                                    onOpacity = {
                                        fadeJob?.cancel(); fadeJob = null; fadeTarget = null
                                        editorViewModel.onPlacementOpacityChanged(it)
                                    },
                                    onOpacityStart = { editorViewModel.onAdjustmentStart() },
                                    onOpacityEnd = { editorViewModel.onAdjustmentEnd() },
                                    onContact = { id, at, view, down -> onTraceContact(editorViewModel, id, at, view, down) },
                                    onTouchDown = {
                                    val now = android.os.SystemClock.uptimeMillis()
                                    touchTimes = (touchTimes + now).filter { now - it <= 1500 }
                                    if (touchTimes.size >= 3) {
                                        showUnlockInstructions = true
                                        hintNonce++
                                        touchTimes = emptyList()
                                    }
                                })
                                UnlockInstructionsPopup(visible = showUnlockInstructions)
                            }

                            // Scan coaching overlay removed: scanning still runs, but the on-screen
                            // progress/hint UI is gone (it crowded the bottom adjustment controls).

                            // Depth-unsupported devices auto-fall-back to Canvas (handled in
                            // ArViewModel), so the old "switch to Canvas in Settings" banner is gone.

                            // "Install ARCore" is only correct when AR truly cannot run. A device without
                            // ARCore installed now runs the CameraX + SphereSLAM standalone path, so gate
                            // this on BOTH backends being unavailable — otherwise the card covers a working
                            // standalone session and tells the artist to install ARCore they don't need.
                            if (editorUiState.editorMode == EditorMode.AR
                                && arUiState.isArCoreAvailabilityResolved
                                && !arUiState.isArCoreAvailable
                                && arUiState.isSphereSlamAvailabilityResolved
                                && !arUiState.isSphereSlamAvailable
                                && !showLibrary && !showSettings
                            ) {
                                com.hereliesaz.graffitixr.design.components.SidewaysLayer {
                                    ArCoreUnavailableOverlay(
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                }
                            }

                            // Confirming a target unmounts DoodleCreationUi right away, and the
                            // doodle build (awaitAnchorTransform, the ORB/SuperPoint pass, the
                            // close-ups) carries on in the background. There is deliberately NO spinner
                            // or "Saving target" cover here: the artist can keep using the AR overlay
                            // while the wall is learned, and the only indicator is the close-up progress
                            // bar at the top of the screen (MainScreen). isConfirmingDoodle still blocks
                            // a SECOND capture from racing the save (see its uses).

                            // isAnchorEstablished means ARCore made an anchor. It says NOTHING about
                            // whether the wall doodle got built, and gating the success banner
                            // on it alone told artists a target was ready when back-projection had
                            // produced no usable points — so the overlay could only ever drift, and
                            // the one screen that could have explained it claimed success instead.
                            // Gate on the thing that actually has to exist.
                            // Not gated on "no design yet": adding artwork doesn't lock the doodle, and
                            // that is exactly when the drift starts to matter.
                            val basePostTargetVisible = arUiState.isAnchorEstablished
                                    && !mainUiState.isCapturingDoodle
                                    && !mainUiState.isConfirmingDoodle
                                    && editorUiState.editorMode == EditorMode.AR
                                    && !showLibrary && !showSettings
                            // A project needs a doodle, a surface outline, or both; the warning is for neither.
                            val hasTarget = hasTrackingTarget(arUiState.wallDoodlePoints, arUiState.surfaceOutline)
                            // With a doodle there is nothing to add here: the rail's guidance callout
                            // (gx.hasDoodle -> gx.arReady) is the one "now open a design" instruction.

                            // No second progress pill: the same paintingProgress already shows as
                            // "n% painted" in RelocStatusBadge in the top HUD stack (below). A separate bar used to
                            // sit at BottomEnd, on the redo button (device session 2026-12-07).

                            // ---- Top HUD: ONE stack (docs/UI_UX.md "Top HUD is one stack") ----
                            // Every read-only top item used to pin itself with its own Alignment and a
                            // fixed top padding, so they overprinted whenever two were up at once (device
                            // screenshots 2026-12-15: SCANNING and the legend over the close-up progress
                            // text, the dark pill into the legend). Now they are rows of one Column: each
                            // takes the height it needs and the next starts below it, at any width.
                            val closeUpProgress by com.hereliesaz.graffitixr.feature.ar.anchor.DoodleBuildProgress.state
                                .collectAsState()
                            // The capture review is a screen of its own: nothing of the HUD is drawn over it.
                            val hudVisible = !showLibrary && !showSettings && !(mainUiState.isCapturingDoodle &&
                                mainUiState.captureStep.let { it == CaptureStep.REVIEW || it == CaptureStep.MASK })
                            val inAr = editorUiState.editorMode == EditorMode.AR

                                                        // RelocState.IDLE means "target not yet confirmed" (UiState.kt) - SEARCHING/
                            // TRACKING both require an established anchor, so the badge is only meaningful
                            // once anchored.
                            val anchoredHud = inAr && hudVisible && arUiState.isAnchorEstablished
                            // Locked = relocalization has actually matched the saved target. Painting
                            // progress is NOT a lock signal (it is 0 on an unpainted wall, and it stays
                            // up after a loss). A standing fusion correction counts only while ARCore
                            // tracks (isScanning): out of a pocket it is HOLDING the pre-loss pose,
                            // which is searching, not locked, until a relock lands.
                            val relocLocked = isWallLocked(arUiState)
                            // Not while the target is still being built (stages 2-3 replace the doodle as
                            // they go, so it can't match yet): the 20 s timer otherwise offered
                            // "Recapture Doodle" mid-build. Shown with the bottom rail-side controls below
                            // (it carries Recapture) instead of the badge.
                            // A return visit has no anchor until the target is found, so this does
                            // not wait for one.
                            val showDoodleSearch = inAr && hudVisible && closeUpProgress == null &&
                                showsDoodleSearch(
                                    hasSavedTarget = mainUiState.hasArCoreDoodle == true ||
                                        arUiState.surfaceOutline.size >= 6,
                                    standalone = arUiState.sphereSlamRuntimeStatus.mode ==
                                        com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.STANDALONE,
                                    anchored = arUiState.isAnchorEstablished,
                                    locked = relocLocked,
                                    capturing = mainUiState.isCapturingDoodle || mainUiState.isWaitingForTap ||
                                        mainUiState.isConfirmingDoodle,
                                )
                            val showRelocBadge = anchoredHud && !showDoodleSearch

                            // Low-light warning: darkness starves tracking (device session 2026-12-07: loss
                            // clustered in the dark frames) and nothing outside the scan phase said so.
                            var lowLight by remember { mutableStateOf(false) }
                            LaunchedEffect(arUiState.lightLevel) {
                                lowLight = LowLightWarningPolicy.next(lowLight, arUiState.lightLevel)
                            }

                            val distanceM = arUiState.distanceToAnchorMeters
                            val showDistance = inAr && hudVisible && arUiState.isAnchorEstablished && distanceM > 0f
                            val showCvLegend = inAr && hudVisible && arUiState.cvPreviewOn &&
                                arUiState.cvPassLegend.isNotEmpty()
                            val showDiag = inAr && hudVisible && editorUiState.showDiagOverlay && !arUiState.isAnchorEstablished

                            // The stack's own height, so the outline's readout chip (a full-screen overlay
                            // with its own crosshair canvas) can start below it.
                            val hudDensity = LocalDensity.current
                            // Held sideways this stack is laid out along the screen's long side, clear of what is
                            // placed by screen position, so nothing else makes room for it then.
                            var hudOwnHeight by remember { mutableStateOf(0.dp) }
                            androidx.compose.runtime.SideEffect {
                                hudStackHeight = if (uiTurn == 0) hudOwnHeight + layerBarHeight else 0.dp
                            }
                            val diagnosticCaptures by arViewModel.diagnosticCaptureCount
                                .collectAsState()
                            val evalFusionOn by arViewModel.evalFusionEnabled.collectAsState()
                            val evalSelfGrowOn by arViewModel.evalSelfGrowEnabled.collectAsState()
                            val evalFeatureMapOn by arViewModel.evalFeatureMapEnabled.collectAsState()
                            val evalAutoFocusOn by arViewModel.evalAutoFocusEnabled.collectAsState()
                            com.hereliesaz.graffitixr.design.components.SidewaysLayer(hudArea) {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        // Ends where the bottom stack begins; what does not fit is scrolled to.
                                        .padding(bottom = hudBottomHeight)
                                        .onSizeChanged { hudOwnHeight = with(hudDensity) { it.height.toDp() } }
                                        .padding(
                                            start = 16.dp, end = 16.dp,
                                            top = maxOf(16.dp, if (hudHelpHeight > 0.dp) HELP_TOGGLE_HEIGHT + hudHelpHeight else 0.dp),
                                        )
                                        .scrollWhenFull(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    if (hudVisible) TimelapseIndicator(timelapse)

                                    // Without the camera AR and Overlay are a blank screen: say why, and offer Settings.
                                    if ((editorUiState.editorMode == EditorMode.AR || editorUiState.editorMode == EditorMode.OVERLAY) &&
                                        permissionRequestedAtLeastOnce && !arUiState.hasCameraPermission && hudVisible
                                    ) {
                                        CameraPermissionDeniedBanner(modifier = Modifier.padding(horizontal = 32.dp))
                                    }

                                    SyncingBadge(
                                        isSyncing = coopState is CoopSessionState.Connected
                                                || coopState is CoopSessionState.Reconnecting,
                                        strings = strings
                                    )

                                    // 1. Distance (start) and relocalization badge (end), one row.
                                    if (showDistance || showRelocBadge) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(end = HELP_TOGGLE_CLEARANCE),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (showDistance) {
                                                DistanceBadge(
                                                    distanceMeters = distanceM,
                                                    imperial = arUiState.isImperialUnits,
                                                )
                                            }
                                            Spacer(Modifier.weight(1f))
                                            if (showRelocBadge) {
                                                RelocStatusBadge(
                                                    isAnchorEstablished = arUiState.isAnchorEstablished,
                                                    paintingProgress = arUiState.paintingProgress,
                                                    locked = relocLocked,
                                                    strings = strings
                                                )
                                            }
                                        }
                                    }

                                    // 2. Close-up build progress: wraps instead of overprinting.
                                    closeUpProgress?.let { step ->
                                        if (hudVisible) {
                                            Column(
                                                modifier = Modifier
                                                    .padding(horizontal = 40.dp)
                                                    .widthIn(max = 420.dp)
                                                    .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
                                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                            ) {
                                                Text(
                                                    text = strings.ar.doodleCloseUpsProgress(step.stage, step.stages, step.done, step.total),
                                                    color = Color.White,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                )
                                                Spacer(Modifier.height(4.dp))
                                                com.hereliesaz.graffitixr.design.components.GxrYieldBar(progress = step.fraction)
                                            }
                                        }
                                    }

                                    // 3. Low-light pill (read-only, so the top band: docs/UI_UX.md "Thumb Range Only").
                                    if (inAr && hudVisible && lowLight) {
                                        Row(
                                            modifier = Modifier
                                                .padding(horizontal = 40.dp)
                                                .widthIn(max = 420.dp)
                                                .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(Modifier.size(8.dp).background(com.hereliesaz.graffitixr.design.theme.StatusWarn, CircleShape))
                                            Text(
                                                // The flashlight is already on: do not tell them to turn it on.
                                                if (arUiState.isFlashlightOn) stringResource(DesignR.string.scan_hint_too_dark_lit)
                                                else strings.ar.scanHintTooDark,
                                                style = MaterialTheme.typography.labelLarge, color = Color.White)
                                        }
                                    }

                                    // Battery, heat or a crawling frame rate: one pill, only while there is something to say.
                                    val warnings = deviceWarnings(
                                        arUiState.batteryLowPercent, arUiState.deviceHot, arUiState.frameRateLow, inAr,
                                    )
                                    if (hudVisible && warnings.isNotEmpty()) {
                                        Column(
                                            modifier = Modifier
                                                .padding(horizontal = 40.dp)
                                                .widthIn(max = 420.dp)
                                                .helped(HelpTopic.DEVICE_WARNING)
                                                .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            warnings.forEach { warning ->
                                                Text(
                                                    text = when (warning) {
                                                        DeviceWarning.BATTERY -> stringResource(
                                                            DesignR.string.warn_battery_low, arUiState.batteryLowPercent ?: 0,
                                                        )
                                                        DeviceWarning.HOT -> stringResource(DesignR.string.warn_phone_hot)
                                                        DeviceWarning.SLOW -> stringResource(DesignR.string.warn_slow)
                                                    },
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = Color.White,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                )
                                            }
                                        }
                                    }

                                    // 4. The CV view's legend: one row per way of looking, in the colour its dots
                                    // have on the design, with how many of its targets the wall has answered.
                                    if (showCvLegend) {
                                        CvPreviewLegend(
                                            title = strings.nav.cvLegendTitle,
                                            rows = arUiState.cvPassLegend,
                                            modifier = Modifier.align(Alignment.End).padding(end = HELP_TOGGLE_CLEARANCE)
                                        )
                                    }

                                    // 5. Diagnostic stats panel (opt-in), last so it never covers the rest.
                                    if (showDiag) {
                                        DiagnosticOverlay(
                                            uiState = arUiState,
                                            modifier = Modifier.align(Alignment.Start)
                                        )
                                    }

                                    // 6. The developer panels, in the same stack so that nothing overlaps.
                                    if (editorUiState.showDiagOverlay && editorUiState.editorMode == EditorMode.AR &&
                                        !showLibrary && !showSettings && !mainUiState.isCapturingDoodle) {
                                        RelocDiagnosticsOverlay(
                                            diagnostics = arUiState.relocDiagnostics,
                                            corroboration = arUiState.corroborationDiagnostics,
                                            fusion = arUiState.fusionDiagnostics,
                                            // `wallDoodlePoints`, NOT `evalLiveMetrics.wallCount`.
                                            //
                                            // evalLiveMetrics is only written while a dev eval log is
                                            // running (`if (evalLogging)` in setTrackingState); in every
                                            // release build it keeps its default, so this row displayed a
                                            // hardcoded 0 forever. It read "FP PTS 0" beside "BACKBONE
                                            // 1500 PTS · 1042 CORR · 1015 IN" on a locked device — and it
                                            // is what made me tell the artist their target had never been
                                            // created when the doodle was right there.
                                            doodlePoints = arUiState.wallDoodlePoints,
                                            paintingProgress = arUiState.paintingProgress,
                                            featureProgress = arUiState.featureProgress,
                                            sphereSlamStatus = arUiState.sphereSlamRuntimeStatus,
                                            hybridKpm = arUiState.hybridKpmDiagnostics,
                                            captureCount = diagnosticCaptures,
                                            onShareReport = { shareDiagnosticBundle() },
                                            fusionEnabled = evalFusionOn,
                                            onToggleFusion = { arViewModel.evalSetFusionEnabled(it) },
                                            selfGrowEnabled = evalSelfGrowOn,
                                            onToggleSelfGrow = { arViewModel.evalSetSelfGrowEnabled(it) },
                                            featureMapEnabled = evalFeatureMapOn,
                                            onToggleFeatureMap = { arViewModel.evalSetFeatureMapEnabled(it) },
                                            autoFocusEnabled = evalAutoFocusOn,
                                            onToggleAutoFocus = { arViewModel.evalSetAutoFocusEnabled(it) },
                                        )
                                    }

                                    // Dev/eval overlay: debug builds only, and off unless the user opts in
                                    // via the Diagnostic Overlay setting (hidden by default).
                                    if (EVAL_OVERLAY_ENABLED && editorUiState.showDiagOverlay && editorUiState.editorMode == EditorMode.AR && !showLibrary && !showSettings && !mainUiState.isCapturingDoodle) {
                                        EvalOverlay(
                                            metrics = arUiState.evalLiveMetrics,
                                            onStartRecord = { arViewModel.evalStartRecording() },
                                            onStopRecord = { arViewModel.evalStopRecording() },
                                            onStartLog = { arViewModel.evalStartLog() },
                                            onStopLog = { arViewModel.evalStopLog() },
                                            onInduceLoss = { arViewModel.evalInduceLoss() },
                                        )
                                    }
                                }
                            }

                            // Line drawing of the phone showing how to move for a better lock (MotionCoach.kt).
                            if (inAr) {
                                coachMotion(
                                    busy = !hudVisible || closeUpProgress != null || arUiState.outline.active ||
                                        mainUiState.isCapturingDoodle || mainUiState.isWaitingForTap ||
                                        mainUiState.isConfirmingDoodle ||
                                        // Only while the code screen covers the view; the QR outlives it.
                                        (hostQr != null && coopState is CoopSessionState.WaitingForGuest) ||
                                        // The "no Doodle" card is already saying what to do.
                                        (arUiState.isAnchorEstablished &&
                                            !hasTrackingTarget(arUiState.wallDoodlePoints, arUiState.surfaceOutline)),
                                    arReady = arUiState.isArReady,
                                    tracking = arUiState.isScanning,
                                    searching = showDoodleSearch,
                                    anchored = arUiState.isAnchorEstablished,
                                    scanPhase = arUiState.scanPhase,
                                    splatCount = arUiState.splatCount,
                                    guest = arUiState.coopRole == CoopRole.GUEST,
                                    reconnecting = coopState is CoopSessionState.Reconnecting,
                                    mono = !arUiState.isHardwareStereoActive,
                                )?.let { motion ->
                                    // Centred in what the HUD and the chrome leave; smaller where that is short.
                                    BoxWithConstraints(
                                        Modifier.fillMaxSize().padding(
                                            top = hudStackHeight,
                                            bottom = aboveChrome + if (uiTurn == 0) hudBottomHeight else 0.dp,
                                        ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MotionCoach(motion, figure = if (maxHeight < 320.dp) 96.dp else 180.dp)
                                    }
                                }
                            }

                            // Surface outline: its readout chip starts below the stack, wherever that ends.
                            if (inAr && arUiState.outline.active && hudVisible) {
                                OutlinePanel(
                                    outline = arUiState.outline,
                                    imperial = arUiState.isImperialUnits,
                                    nav = navStrings,
                                    onShutter = { arViewModel.onOutlineShutter() },
                                    onUndo = { arViewModel.undoOutline() },
                                    onClear = { arViewModel.clearOutline() },
                                    onRemove = { arViewModel.removeOutlineCorner() },
                                    onSave = { arViewModel.saveOutline() },
                                    bottomClearance = aboveChrome,
                                )
                            }

                            if (showLayerBar) {
                                com.hereliesaz.graffitixr.design.convey.StencilLayerBar(
                                    colors = layerSheets.map { it.color },
                                    selected = editorUiState.selectedStencilSheet,
                                    onSelect = { editorViewModel.onSelectStencilSheet(it) },
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = 8.dp, end = HELP_TOGGLE_CLEARANCE)
                                        .onSizeChanged { layerBarHeightPx = it.height }
                                        .onGloballyPositioned { layerBarBottomPx = it.boundsInRoot().bottom },
                                )
                            }

                            val stepPlan = editorUiState.stepPlan
                            if (showStepBar && stepPlan != null) {
                                com.hereliesaz.graffitixr.design.convey.StepBar(
                                    swatches = editorUiState.stepSwatches,
                                    current = stepPlan.current,
                                    done = stepPlan.done,
                                    colours = stepPlan.colours || stepPlan.source != StepSource.TONES,
                                    lines = stepBarLines(editorUiState, stepPlan),
                                    actions = com.hereliesaz.graffitixr.design.convey.StepBarActions(
                                        onSelect = { editorViewModel.onStepSelected(it) },
                                        onBack = { editorViewModel.onStepBack() },
                                    ),
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        // Over the tripod's view too: either phone can change coats.
                                        .zIndex(1f)
                                        .padding(top = 8.dp, end = HELP_TOGGLE_CLEARANCE)
                                        .onSizeChanged { layerBarHeightPx = it.height }
                                        .onGloballyPositioned { layerBarBottomPx = it.boundsInRoot().bottom },
                                )
                            }

                            if (editorUiState.editorMode == EditorMode.AR && !showLibrary && !showSettings) {
                                com.hereliesaz.graffitixr.design.components.SidewaysLayer {
                                    AnchorLockFlash(isAnchorEstablished = arUiState.isAnchorEstablished, strings = strings)
                                }
                            }

                            // Screenshots follow the overlay's opt-in, and only it. The numeric
                            // recorder inside the view model runs unconditionally — it is memory —
                            // but writing PNGs of the user's camera feed to disk is not something to
                            // do because the app felt like it.
                            LaunchedEffect(editorUiState.showDiagOverlay) {
                                arViewModel.setDiagnosticCaptureEnabled(editorUiState.showDiagOverlay)
                            }
                            // Keyed on Unit: the collector must outlive every recomposition, or a
                            // request raised while the overlay is mid-recompose lands in a
                            // subscriber that no longer exists and the capture is silently lost.
                            LaunchedEffect(Unit) {
                                arViewModel.captureRequests.collect { trigger ->
                                    // Naming and counting are the view model's, because this
                                    // collector is torn down and restarted on every rotation while
                                    // the session it is numbering is not.
                                    val dest = arViewModel.nextDiagnosticCaptureFile(trigger)
                                    try {
                                        captureWindowToPng(this@MainActivity, dest)
                                        arViewModel.onDiagnosticCaptureWritten(trigger, dest.name)
                                    } catch (ce: kotlinx.coroutines.CancellationException) {
                                        // Disposal, not a failure. Recording it as one would put a
                                        // "(failed)" line in every report from a session that
                                        // simply ended.
                                        throw ce
                                    } catch (e: Exception) {
                                        arViewModel.onDiagnosticCaptureFailed(
                                            trigger, e.message ?: e.javaClass.simpleName,
                                        )
                                        Timber.w(e, "diagnostic capture failed for $trigger")
                                    }
                                }
                            }

                            // Relocalization state — available in RELEASE too, behind the same opt-in
                            // Diagnostic Overlay setting. The eval panel below is a dev instrument and
                            // stays debug-only, but "is relocalization working, and if not which gate
                            // is it missing" is the question an artist in the field needs answered,
                            // and it was only reachable through logcat on a debug build.


                            if (hudVisible) OffscreenIndicators(
                                uiState = editorUiState,
                                arUiState = arUiState,
                                screenSize = fullSize,
                                modeAdj = if (editorUiState.editorMode != EditorMode.DESIGN) {
                                    editorUiState.modeAdjustments[editorUiState.editorMode] ?: ModeAdjustment()
                                } else {
                                    ModeAdjustment()
                                },
                                topClearance = maxOf(underHud, layerBarHeight),
                                bottomClearance = aboveChrome,
                            )

                            // Tap-to-distance (Sub-project C): live center reticle + a distance chip
                            // pinned at each tapped wall mark. `isDepthApiSupported` follows the
                            // "ARCore depth" setting and is false when the artist or safe mode
                            // disabled it (see ArViewModel.applyArCoreDepthMode). Depth is also
                            // available from hardware stereo (isHardwareStereoActive) and from VIO-baseline
                            // triangulation (currentCenterDepth > 0f populated in ArRenderer),
                            // both of which reach ArUiState, so gate on those instead.
                            //
                            // Eval-only instrumentation (DistanceFormat lives under feature.ar.eval),
                            // but this condition was missing the diagnostic gate the sibling EvalOverlay
                            // above has — so it rendered for every artist, in every build, whenever
                            // depth was available (which is most of the time once VIO is triangulating).
                            // Also never cleared: a tapMark from placing the target stays in
                            // arUiState.tapMarks and keeps drawing its yellow label indefinitely, right
                            // where the artist tapped to place it — a stray, unlabelled mark with no
                            // way to dismiss it. Gated the same way EvalOverlay already is.
                            val hasDepth = arUiState.isHardwareStereoActive || arUiState.currentCenterDepth > 0f
                            if (EVAL_OVERLAY_ENABLED && editorUiState.showDiagOverlay &&
                                editorUiState.editorMode == EditorMode.AR && !showLibrary && !showSettings && hasDepth
                            ) {
                                androidx.compose.material3.Text(
                                    text = com.hereliesaz.graffitixr.feature.ar.eval.DistanceFormat.format(
                                        arUiState.currentCenterDepth, arUiState.isImperialUnits
                                    ),
                                    color = androidx.compose.ui.graphics.Color.Cyan,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                                arUiState.tapMarks.forEach { mark ->
                                    androidx.compose.material3.Text(
                                        text = com.hereliesaz.graffitixr.feature.ar.eval.DistanceFormat.format(
                                            mark.distanceMeters, arUiState.isImperialUnits
                                        ),
                                        color = androidx.compose.ui.graphics.Color.Yellow,
                                        modifier = Modifier.align(
                                            androidx.compose.ui.BiasAlignment(mark.nx * 2f - 1f, mark.ny * 2f - 1f)
                                        )
                                    )
                                }
                            }

                            // Auto-fired by AR state, so it must yield to any user-driven modal
                            // rather than stack on top of it. Stays true in state and re-renders
                            // once the higher-priority modal dismisses.
                            if (arUiState.showCoopNotFoundDialog && !anyModalActive) {
                                com.hereliesaz.graffitixr.design.components.SidewaysLayer {
                                    CoopNotFoundDialog(
                                        onDismiss = { arViewModel.dismissCoopNotFoundDialog() },
                                        onHost = { arViewModel.startHosting() },
                                        onSearch = {
                                            arViewModel.dismissCoopNotFoundDialog()
                                            qrScannerLauncher.launch(ScanOptions().apply {
                                                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                                setPrompt("Scan host QR code")
                                                setBeepEnabled(false)
                                                setOrientationLocked(false)
                                            })
                                        },
                                        canHost = arUiState.isAnchorEstablished && arUiState.splatCount > 0,
                                        strings = strings
                                    )
                                }
                            }

                            // No separate "just tap the screen" hint here: DoodleCreationUi's own card is the one
                            // instruction while a capture is up (the guidance graph is suppressed for it too).
                            if (mainUiState.isCapturingDoodle) {
                                // The detector's features in the review photo, found once per capture, off the
                                // main thread; the review draws them split by the marks mask.
                                val reviewPhoto = arUiState.tempCaptureBitmap
                                val reviewKeypoints by produceState<FloatArray?>(initialValue = null, key1 = reviewPhoto) {
                                    value = null
                                    value = reviewPhoto?.let { arViewModel.detectReviewKeypoints(it) }
                                }
                                DoodleCreationUi(
                                    rawBitmap = arUiState.tempCaptureBitmap,
                                    annotatedBitmap = arUiState.annotatedCaptureBitmap,
                                    keypoints = reviewKeypoints,
                                    // Confirm reads the mask AFTER the queued mark erases are applied,
                                    // not from this composition's snapshot.
                                    latestCapture = { arViewModel.awaitLatestDoodleCapture() },
                                    captureStep = mainUiState.captureStep,
                                    isWaitingForTap = mainUiState.isWaitingForTap,
                                    hasCleanWall = arUiState.hasCleanWall,
                                    onCleanWallPhoto = { arViewModel.requestCleanWallPhoto() },
                                    onCancel = { mainViewModel.cancelTapMode() },
                                    strings = strings,
                                    onConfirmDoodle = { bitmap, mask ->
                                        if (
                                            arUiState.sphereSlamRuntimeStatus.mode ==
                                                com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.STANDALONE
                                        ) {
                                            mainViewModel.onConfirmStandaloneTargetCreation(
                                                bitmap,
                                                mask,
                                                arViewModel.standaloneFingerprintPlacementForConfirm(),
                                            )
                                        } else {
                                            arViewModel.setInitialAnchorFromCapture()
                                            mainViewModel.onConfirmDoodleCreation(
                                                bitmap,
                                                mask,
                                                arUiState.doodleDepthBuffer,
                                                arUiState.doodleDepthBufferWidth,
                                                arUiState.doodleDepthBufferHeight,
                                                arUiState.doodleDepthStride,
                                                arUiState.doodleCaptureIntrinsics,
                                                arUiState.doodleCaptureViewMatrix,
                                                arUiState.doodleCaptureWallPlane,
                                                // rotationNeeded, as recorded at capture. The bitmap
                                                // and intrinsics above were already rotated by it; the
                                                // view matrix now follows (Phase 0, convention B).
                                                arUiState.doodleDisplayRotation,
                                                arUiState.doodleCaptureEnvironment,
                                                onAbandoned = { arViewModel.cancelInitialAnchorFromCapture() },
                                            )
                                        }
                                    },
                                    onRetake = {
                                        mainViewModel.onRetakeCapture()
                                        // clearCaptureForRetry (not clearTapHighlights) — it also nulls
                                        // tempCaptureBitmap/annotatedCaptureBitmap/doodleCaptureWallPlane.
                                        // Without that, the LaunchedEffect above sees the SAME rejected
                                        // capture still non-null and immediately re-fires straight back
                                        // to Review with the identical bitmap: Retake was a no-op loop.
                                        arViewModel.clearCaptureForRetry()
                                        if (!mainUiState.captureOriginatedFromTap) {
                                            arViewModel.requestCapture()
                                        }
                                    },
                                    onEraseAtPoint = { nx, ny -> arViewModel.removeMarkAt(nx, ny) },
                                    // The hint sentence is drawn by the stage chrome, right above its Edges chip, when
                                    // that chip is on screen; only then is the centred hint left out here.
                                    edgesAvailable = chromeCaptureHint,
                                    bottomClearance = aboveChrome,
                                )

                            }

                            if (showSaveDialog) {
                                SaveProjectDialog(
                                    // Pre-fill with the project's actual name, not its id: editorUiState
                                    // carries only the UUID, which has no business appearing in an
                                    // editable text field. dashboardUiState.currentProjectName is kept
                                    // in sync by DashboardViewModel (set on open/create, and below on a
                                    // successful save) — a bare tap-Save-without-editing here now
                                    // re-saves under the same real name instead of clobbering it with
                                    // the UUID.
                                    initialName = dashboardUiState.currentProjectName ?: stringResource(DesignR.string.new_project_name),
                                    onDismissRequest = { if (!isSavingProject) showSaveDialog = false },
                                    isBusy = isSavingProject,
                                    onSaveRequest = { name ->
                                        if (!isSavingProject) {
                                            isSavingProject = true
                                            lifecycleScope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) { arViewModel.saveProjectWallMap() }
                                                    editorViewModel.saveProject(name) { saved ->
                                                        isSavingProject = false
                                                        if (saved) {
                                                            dashboardViewModel.onProjectRenamed(name)
                                                            showSaveDialog = false
                                                        }
                                                    }
                                                } catch (e: Exception) {
                                                    isSavingProject = false
                                                    if (e is kotlinx.coroutines.CancellationException) throw e
                                                    android.util.Log.e("MainActivity", "Failed to save wall map", e)
                                                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(com.hereliesaz.graffitixr.design.feedback.HudMessages.appString(com.hereliesaz.graffitixr.design.R.string.msg_project_save_failed), long = true)
                                                }
                                            }
                                        }
                                    },
                                    strings = strings
                                )
                            }

                            if (dashboardUiState.showNewProjectDialog && newProjectPhoto != null) {
                                SaveProjectDialog(
                                    initialName = newProjectNameHint ?: stringResource(DesignR.string.new_project_name),
                                    onDismissRequest = {
                                        newProjectPhoto = null
                                        dashboardViewModel.dismissNewProjectDialog()
                                    },
                                    isBusy = dashboardUiState.isCreatingProject,
                                    onSaveRequest = { name ->
                                        // The chosen photo waits for the new project to be live (the effect above), so it can
                                        // never land on a project that was open before.
                                        createdProjectPhoto = newProjectPhoto
                                        newProjectPhoto = null
                                        pickImageForNewProject = true
                                        dashboardViewModel.onCreateProject(name)
                                    },
                                    strings = strings
                                )
                            }


                            // "Open" stages a replace instead of applying it immediately when a
                            // design is already placed (EditorViewModel.onAddLayer) — surface that
                            // as a confirmation here rather than silently losing the artist's
                            // placement work.
                            if (editorUiState.pendingReplaceUri != null) {
                                com.hereliesaz.graffitixr.design.components.GxrDialog(
                                    confirmHelp = HelpTopic.REPLACE_PICTURE,
                                    title = stringResource(DesignR.string.replace_design_title),
                                    confirmLabel = stringResource(DesignR.string.replace_design_confirm),
                                    onConfirm = { editorViewModel.confirmReplaceDesign() },
                                    dismissLabel = stringResource(DesignR.string.dialog_cancel),
                                    onDismiss = { editorViewModel.cancelReplaceDesign() },
                                ) {
                                    com.hereliesaz.graffitixr.design.components.GxrDialogText(stringResource(DesignR.string.replace_design_text))
                                }
                            }

                            if (showStencilLayers && editorUiState.design?.isStencil == true) {
                                val stencil = editorUiState.design!!
                                com.hereliesaz.graffitixr.design.components.GxrDialog(
                                    confirmHelp = HelpTopic.CLOSE,
                                    title = "Stencil layers",
                                    confirmLabel = "Done",
                                    onConfirm = { showStencilLayers = false },
                                    onDismiss = { showStencilLayers = false },
                                ) {
                                        val sw = com.hereliesaz.graffitixr.design.convey.GxrConvey.switchColors
                                        LazyColumn(Modifier.heightIn(max = 440.dp)) {
                                            if (stencil.stencilSheets.isNotEmpty()) {
                                                items(stencil.stencilSheets.size) { index ->
                                                    val sheet = stencil.stencilSheets[index]
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.fillMaxWidth(),
                                                    ) {
                                                        compose.conveyance.foundation.ConveySwitch(
                                                            modifier = Modifier.helped(HelpTopic.LAYER_VISIBLE),
                                                            checked = sheet.visible,
                                                            onCheckedChange = { editorViewModel.onToggleImportedStencilSheet(index) },
                                                            affordance = compose.conveyance.ConveyAffordance.None,
                                                            checkedTrackColor = sw.checkedTrack,
                                                            checkedThumbColor = sw.checkedThumb,
                                                            uncheckedTrackColor = sw.uncheckedTrack,
                                                            uncheckedThumbColor = sw.uncheckedThumb,
                                                            contentDescription = sheet.name,
                                                            minTouchTarget = compose.conveyance.tokens.ConveySize.Component.MinTouchTarget,
                                                        )
                                                        // Tap a layer's name to point the adjustments panel at it alone; tap it again for
                                                        // the whole picture. Moving, scaling and rotating always apply to every layer.
                                                        val picked = editorUiState.selectedStencilSheet == index
                                                        Text(
                                                            text = sheet.name,
                                                            color = if (picked) com.hereliesaz.graffitixr.design.theme.BrandColors.Accent else Color.Unspecified,
                                                            fontWeight = if (picked) FontWeight.Bold else FontWeight.Normal,
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .heightIn(min = 48.dp)
                                                                .helped(HelpTopic.LAYER_ONE)
                                                                .clickable { editorViewModel.onSelectStencilSheet(if (picked) null else index) }
                                                                .wrapContentHeight(Alignment.CenterVertically),
                                                        )
                                                    }
                                                }
                                            } else {
                                                // Older .gxr projects retain their three-tone stencil masks.
                                                val legacy = listOf(
                                                    com.hereliesaz.graffitixr.common.model.StencilView.BASE,
                                                    com.hereliesaz.graffitixr.common.model.StencilView.MIDTONE,
                                                    com.hereliesaz.graffitixr.common.model.StencilView.SECONDARY,
                                                )
                                                val visible = stencil.stencilVisibleLayers
                                                    ?: StencilTones.visibleMask(stencil.stencilView)
                                                items(legacy.size) { index ->
                                                    val sheet = legacy[index]
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.fillMaxWidth(),
                                                    ) {
                                                        compose.conveyance.foundation.ConveySwitch(
                                                            modifier = Modifier.helped(HelpTopic.LAYER_VISIBLE),
                                                            checked = visible and StencilTones.visibleMask(sheet) != 0,
                                                            onCheckedChange = { editorViewModel.onToggleStencilSheet(sheet) },
                                                            affordance = compose.conveyance.ConveyAffordance.None,
                                                            checkedTrackColor = sw.checkedTrack,
                                                            checkedThumbColor = sw.checkedThumb,
                                                            uncheckedTrackColor = sw.uncheckedTrack,
                                                            uncheckedThumbColor = sw.uncheckedThumb,
                                                            contentDescription = sheet.name.lowercase().replaceFirstChar { it.uppercase() },
                                                            minTouchTarget = compose.conveyance.tokens.ConveySize.Component.MinTouchTarget,
                                                        )
                                                        Text(sheet.name.lowercase().replaceFirstChar { it.uppercase() })
                                                    }
                                                }
                                            }
                                        }
                                }
                            }

                            // Not over another dialog.
                            if (!showSettings && !showSaveDialog && !dashboardUiState.showNewProjectDialog &&
                                pendingCrashReport == null && permissionSteps.isEmpty() && currentRoute == LIBRARY_ROUTE
                            ) {
                                LibraryNagSheet(
                                    hasProject = dashboardUiState.availableProjects.isNotEmpty(),
                                    dismissed = nagDismissed,
                                    onDismiss = { nagDismissed = true },
                                    onClaim = { lifecycleScope.launch { PromoClaim.claim(this@MainActivity) } },
                                )
                            }

                            if (stencilOffer) {
                                LibraryNagSheet(
                                    hasProject = true,
                                    dismissed = false,
                                    onDismiss = { stencilOffer = false },
                                    onClaim = { lifecycleScope.launch { PromoClaim.claim(this@MainActivity) } },
                                )
                            }

                            if (showSettings && !showSaveDialog && !dashboardUiState.showNewProjectDialog) {
                                androidx.compose.ui.window.Dialog(
                                    onDismissRequest = { showSettings = false },
                                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
                                ) {
                                val dashboardUiState by dashboardViewModel.uiState.collectAsState()
                                val cloudAnchorConsent = remember { CloudAnchorConsent.of(applicationContext) }
                                val cloudAnchors by cloudAnchorConsent.state.collectAsState()
                                val promoOffered = remember { PromoClaim.available(applicationContext) }
                                var promoClaiming by remember { mutableStateOf(false) }
                                com.hereliesaz.graffitixr.design.components.TurnedWhole {
                                SettingsScreen(
                                    onClaimStencilArtist = if (promoOffered) {
                                        {
                                            if (!promoClaiming) {
                                                promoClaiming = true
                                                lifecycleScope.launch {
                                                    try { PromoClaim.claim(this@MainActivity) } finally { promoClaiming = false }
                                                }
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                    currentVersion = BuildConfig.VERSION_NAME,
                                    cloudAnchorsAllowed = cloudAnchors == CloudAnchorConsent.State.ALLOWED,
                                    onCloudAnchorsChanged = { cloudAnchorConsent.set(it) },
                                    onShowPermissionGuide = {
                                        showSettings = false
                                        startPermissionFlow()
                                    },
                                    releasesPageError = dashboardUiState.releasesPageError,
                                    currentLanguage = language,
                                    onLanguageChanged = { settingsViewModel.setLanguage(it) },
                                    isRightHanded = editorUiState.isRightHanded,
                                    onHandednessChanged = { editorViewModel.toggleHandedness() },
                                    crashReportingConsent = crashReportingConsent,
                                    onCrashReportingConsentChanged = { settingsViewModel.setCrashReportingConsent(it) },
                                    crashReportToken = crashReportToken,
                                    developerCrashUpload = BuildConfig.DEBUG,
                                    onCrashReportTokenChanged = { settingsViewModel.setCrashReportToken(it) },
                                    showDiagOverlay = editorUiState.showDiagOverlay,
                                    onDiagOverlayChanged = { editorViewModel.toggleDiagOverlay() },
                                    showFeaturePoints = editorUiState.showFeaturePoints,
                                    onFeaturePointsChanged = { editorViewModel.toggleFeaturePoints() },
                                    showPlaneGrids = editorUiState.showPlaneGrids,
                                    onPlaneGridsChanged = { editorViewModel.togglePlaneGrids() },
                                    showPoints = editorUiState.showPoints,
                                    onPointsChanged = { editorViewModel.togglePoints() },
                                    cameraTargetFps = arUiState.cameraTargetFps,
                                    onCameraTargetFpsChanged = { arViewModel.setCameraTargetFps(it) },
                                    arCoreEnabled = arUiState.arCoreEnabled,
                                    arCoreBackendActive = arUiState.isArCoreAvailable
                                        .takeIf { arUiState.isArCoreAvailabilityResolved },
                                    onArCoreEnabledChanged = { arViewModel.setArCoreEnabled(it) },
                                    arCoreDepthEnabled = arUiState.arCoreDepthEnabled,
                                    onArCoreDepthEnabledChanged = { arViewModel.setArCoreDepthEnabled(it) },
                                    monocularDepthEnabled = arUiState.monocularDepthEnabled,
                                    onMonocularDepthEnabledChanged = { arViewModel.setMonocularDepthEnabled(it) },
                                    // On only while all four triggers are armed; toggling sets all four.
                                    powerSaving = arUiState.throttleOnThermal && arUiState.throttleOnPowerSave &&
                                        arUiState.throttleOnLowBattery && arUiState.throttleOnLag,
                                    onPowerSavingChanged = { arViewModel.setPowerSaving(it) },
                                    adaptiveRateEnabled = arUiState.adaptiveRateEnabled,
                                    onAdaptiveRateEnabledChanged = { arViewModel.setAdaptiveRateEnabled(it) },
                                    linkContributeEnabled = arUiState.linkContributeEnabled,
                                    onLinkContributeChanged = { arViewModel.setLinkContributeEnabled(it) },
                                    sharedCameraEnabled = arUiState.sharedCameraEnabled,
                                    onSharedCameraEnabledChanged = { on ->
                                        val apply = { arViewModel.setSharedCameraAndRestart(on) { this@MainActivity.restartApp() } }
                                        // Save first; with no project open there is nothing to save (and
                                        // saving would create one). A failed save keeps the app running.
                                        if (editorUiState.projectId == null) apply()
                                        else editorViewModel.saveProject { saved -> if (saved) apply() }
                                    },
                                    ambientScanEnabled = arUiState.ambientScanEnabled,
                                    onAmbientScanEnabledChanged = { arViewModel.setAmbientScanEnabled(it) },
                                    changePassEnabled = arUiState.changePassEnabled,
                                    hasCleanWall = arUiState.hasCleanWall,
                                    onChangePassEnabledChanged = { arViewModel.setChangePassEnabled(it) },
                                    cvPreviewOn = arUiState.cvPreviewOn,
                                    onCvPreviewChanged = { on -> if (on != arUiState.cvPreviewOn) arViewModel.toggleCvPreview() },
                                    isImperialUnits = arUiState.isImperialUnits,
                                    onImperialUnitsChanged = { arViewModel.setImperialUnits(it) },
                                    backgroundColor = editorUiState.canvasBackground.toArgb(),
                                    onBackgroundColorChanged = { argb -> settingsViewModel.setBackgroundColor(argb) },
                                    coverageGlow = arUiState.coverageGlow,
                                    onCoverageGlowColorChanged = { arViewModel.setCoverageGlowColor(it) },
                                    onCoverageGlowIntensityChanged = { arViewModel.setCoverageGlowIntensity(it) },
                                    onCoverageGlowStyleChanged = { arViewModel.setCoverageGlowStyle(it) },
                                    anticipation = arUiState.anticipation,
                                    onAnticipationChanged = { arViewModel.setAnticipationSettings(it) },
                                    doodleFeatures = arUiState.doodleFeatures,
                                    onDoodleFeaturesChanged = { arViewModel.setDoodleFeatures(it) },
                                    onOpenReleasesPage = { dashboardViewModel.openReleasesPage(this@MainActivity) },
                                    onResetTutorials = {
                                        settingsViewModel.resetCompletedTutorials()
                                    },
                                    onClose = { showSettings = false },
                                    strings = strings
                                )
                                }
                                }
                            }

                            // The first Host or Join shows the two-phone tutorial (LinkIntro.kt) before the
                            // code or the scanner.
                            val linkSeen by mainViewModel.completedTutorials.collectAsState()
                            val linkSeenLoaded by mainViewModel.completedTutorialsLoaded.collectAsState()
                            val hostWaiting = hostQr != null && coopState is CoopSessionState.WaitingForGuest
                            val linkIntroDue = linkSeenLoaded && LINK_INTRO_KEY !in linkSeen
                            if (hostWaiting && !linkIntroDue) {
                                CoopHostQrOverlay(
                                    qrPayload = hostQr!!,
                                    onStopSharing = { arViewModel.leaveSession() },
                                )
                            }
                            if (showJoinScanner && linkSeenLoaded && !linkIntroDue) {
                                CoopJoinQrScannerOverlay(
                                    onScanned = { qr ->
                                        showJoinScanner = false
                                        arViewModel.joinFromQr(qr)
                                    },
                                    onCancelled = { showJoinScanner = false },
                                )
                            }
                            if (arUiState.coopRole == CoopRole.GUEST && arUiState.tripodView) {
                                CoopTripodView(
                                    frame = arUiState.tripodFrame,
                                    waiting = stringResource(DesignR.string.link_tripod_waiting),
                                )
                            }
                            val glassesState by arViewModel.glassesSessionState.collectAsState()
                            // ---- Bottom: ONE stack, on top of the stage chrome (docs/UI_UX.md "Bottom is one stack") ----
                            // A running capture has its own controls there, so the stack stands aside for it.
                            com.hereliesaz.graffitixr.design.components.SidewaysLayer(hudArea) {
                                val bottomDensity = LocalDensity.current
                                val stacked = !arUiState.outline.active && !mainUiState.isCapturingDoodle && !mainUiState.isWaitingForTap
                                if (!stacked) androidx.compose.runtime.SideEffect { hudBottomHeight = 0.dp }
                                if (stacked) Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .onSizeChanged { hudBottomHeight = with(bottomDensity) { it.height.toDp() } }
                                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                                        .scrollWhenFull(),
                                    horizontalAlignment = if (editorUiState.isRightHanded) Alignment.Start else Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (editorUiState.showDiagOverlay && editorUiState.editorMode == EditorMode.AR &&
                                        !showLibrary && !showSettings && !arUiState.isAnchorEstablished
                                    ) {
                                        DiagPopup(
                                            diagLog = arUiState.diagLog,
                                            modifier = Modifier.align(Alignment.Start),
                                            strings = strings
                                        )
                                    }

                                    if (basePostTargetVisible && !hasTarget) {
                                        DoodleIncompleteOverlay(
                                            onRecapture = {
                                                // Same effect as the rail's Doodle item.
                                                arViewModel.clearCaptureForRetry()
                                                arViewModel.cancelOutline()
                                                // Close up or over a tabletop, an ARCore phone switches to the standalone tracker first.
                                                arViewModel.prepareCloseRangeBackend()
                                                mainViewModel.startDoodleCapture()
                                            },
                                            modifier = Modifier.align(Alignment.CenterHorizontally)
                                        )
                                    }
                                    var askRecapture by remember { mutableStateOf(false) }
                                    val recapture: () -> Unit = {
                                        // Same effect as the rail's Target item.
                                        arViewModel.clearCaptureForRetry()
                                        arViewModel.cancelOutline()
                                        // Close up or over a tabletop, an ARCore phone switches to the standalone tracker first.
                                        arViewModel.prepareCloseRangeBackend()
                                        mainViewModel.startDoodleCapture()
                                    }
                                    val seenTutorials by mainViewModel.completedTutorials.collectAsState()
                                    if (askRecapture) {
                                        val answered = {
                                            askRecapture = false
                                            mainViewModel.markTutorialCompletePersistent(RECAPTURE_KEY)
                                        }
                                        com.hereliesaz.graffitixr.design.components.GxrPopup(
                                            title = strings.ar.relocRecapture,
                                            confirmLabel = strings.ar.relocRecapture,
                                            onConfirm = { answered(); recapture() },
                                            onDismiss = answered,
                                            dismissLabel = strings.common.cancel,
                                            confirmHelp = HelpTopic.RECAPTURE,
                                        ) {
                                            com.hereliesaz.graffitixr.design.components.GxrDialogText(
                                                stringResource(DesignR.string.hint_recapture)
                                            )
                                        }
                                    }
                                    if (showDoodleSearch) {
                                        // A saved target exists but is not matched: say so, point the
                                        // artist the way the saved compass attitude says, and after a
                                        // while offer to recapture. Sensors run only while this is shown.
                                        SavedDoodleSearchStatus(
                                            savedQuaternion = mainUiState.savedDoodleQuaternion,
                                            savedMagneticAccuracy = mainUiState.savedDoodleMagneticAccuracy,
                                            doodleSearchKey = mainUiState.loadedProjectId,
                                            canRecapture = !mainUiState.isConfirmingDoodle &&
                                                !mainUiState.isCapturingDoodle && !mainUiState.isWaitingForTap,
                                            onRecapture = {
                                                if (RECAPTURE_KEY in seenTutorials) recapture() else askRecapture = true
                                            },
                                            strings = strings
                                        )
                                    }
                                    if (arUiState.coopRole == CoopRole.GUEST &&
                                        (coopState is CoopSessionState.Connected || coopState is CoopSessionState.Reconnecting)) {
                                        CoopSpectatorBanner(
                                            peerName = (coopState as? CoopSessionState.Connected)?.peerName ?: "host",
                                            isReconnecting = coopState is CoopSessionState.Reconnecting,
                                            contributing = arUiState.linkContributing.takeIf { arUiState.linkContributeEnabled },
                                            onLeave = { arViewModel.leaveSession() },
                                        )
                                    }
                                    when (val s = glassesState) {
                                        is com.hereliesaz.graffitixr.feature.ar.GlassesSessionState.Active ->
                                            com.hereliesaz.graffitixr.ui.glasses.GlassesStatusBanner(
                                                isFallback = false,
                                                fallbackReason = null,
                                                onReconnect = {},
                                                onLeave = { arViewModel.endGlassesSession() },
                                            )
                                        is com.hereliesaz.graffitixr.feature.ar.GlassesSessionState.Fallback ->
                                            com.hereliesaz.graffitixr.ui.glasses.GlassesStatusBanner(
                                                isFallback = true,
                                                fallbackReason = s.reason,
                                                onReconnect = { arViewModel.startGlassesSession() },
                                                onLeave = { arViewModel.endGlassesSession() },
                                            )
                                        else -> Unit
                                    }
                                }
                            }
                            when (val s = glassesState) {
                                is com.hereliesaz.graffitixr.feature.ar.GlassesSessionState.PairingPrompt -> {
                                    com.hereliesaz.graffitixr.design.components.SidewaysLayer {
                                        com.hereliesaz.graffitixr.ui.glasses.GlassesPairingOverlay(
                                            onCancel = { arViewModel.endGlassesSession() },
                                        )
                                    }
                                }
                                is com.hereliesaz.graffitixr.feature.ar.GlassesSessionState.CalibrationPrompt -> {
                                    com.hereliesaz.graffitixr.ui.glasses.CalibrationOverlay(
                                        progress = s.progress,
                                        onTap = { point -> arViewModel.submitCalibrationTap(point) },
                                    )
                                }
                                // Active and Fallback banners are in the rail-side column above.
                                else -> Unit
                            }
                        }
                    }
                    // Nothing in the chrome is usable from the Library or Settings, so none of it is shown there.
                    // Not once a doodle is captured and under review: that flow owns the screen. While it waits for the
                    // tap (the default in Place) the chrome stays, and the capture controls sit above it.
                    val chromePolicy = arRailBackendPolicy(
                        arCoreAvailabilityResolved = arUiState.isArCoreAvailabilityResolved,
                        arCoreAvailable = arUiState.isArCoreAvailable,
                        sphereSlamAvailabilityResolved = arUiState.isSphereSlamAvailabilityResolved,
                        sphereSlamAvailable = arUiState.isSphereSlamAvailable,
                    )
                    val doodleAvailable = chromePolicy.doodleRailEnabled &&
                        !(chromePolicy.standalone && arUiState.coopRole == CoopRole.GUEST)
                    val savedDoodle = backendHasDoodle(
                        arUiState, mainUiState.hasArCoreDoodle, mainUiState.hasSphereSlamTarget,
                    )
                    var chromePrompt by remember { mutableStateOf(false) }
                    val linkScreenUp = hostQr != null && coopState is CoopSessionState.WaitingForGuest
                    val glassesSetup by arViewModel.glassesSessionState.collectAsState()
                    val glassesScreenUp =
                        glassesSetup is com.hereliesaz.graffitixr.feature.ar.GlassesSessionState.PairingPrompt ||
                            glassesSetup is com.hereliesaz.graffitixr.feature.ar.GlassesSessionState.CalibrationPrompt
                    if (!showLibrary && !showSettings && firstRunStage == FirstRunStage.NONE &&
                        // A confirmation sheet is a full-screen layer of its own: the chrome would draw over its
                        // buttons (the first-run photo sheet showed no way to choose a photo).
                        !showFirstRunPhotoExplainer && editorUiState.pendingReplaceUri == null &&
                        !(showStencilLayers && editorUiState.design?.isStencil == true) &&
                        !askWallPhotoAsCleanWall && !showSaveDialog && !dashboardUiState.showNewProjectDialog &&
                        // Link's code and the glasses' setup screens are full-screen too.
                        !linkScreenUp && !glassesScreenUp &&
                        pendingCrashReport == null) StageChromeHost(
                        editorViewModel = editorViewModel,
                        editorUiState = editorUiState,
                        arUiState = arUiState,
                        tools = tools,
                        currentRoute = currentRoute,
                        toolsOpen = toolsOpen,
                        onToolsOpen = { toolsOpen = it },
                        onRoute = { r -> navController.replaceWith(r) },
                        doodleAvailable = doodleAvailable,
                        doodleCapturing = mainUiState.isWaitingForTap,
                        markingDoodle = mainUiState.isCapturingDoodle || mainUiState.isConfirmingDoodle,
                        onCaptureHintShown = { chromeCaptureHint = it },
                        onChromeHeight = { chromeHeight = it },
                        onPromptShown = { chromePrompt = it },
                        frozen = mainUiState.isTouchLocked,
                        onUnlockHint = { unlockHintTick++ },
                        onFreeze = {
                            mainViewModel.setTouchLocked(true)
                            editorViewModel.onDismissPanel()
                        },
                        designSizeMeters = designSizeMeters.takeIf {
                            editorUiState.editorMode == EditorMode.AR && arUiState.isAnchorEstablished
                        },
                        torchControl = {
                            if (editorUiState.editorMode == EditorMode.AR) SharedCameraFields(arUiState, arViewModel)
                            TorchStrengthField(
                                cameraController,
                                torchStrengthApplies(
                                    editorUiState.editorMode, arUiState.isFlashlightOn,
                                    arUiState.isArCoreAvailabilityResolved, arUiState.isArCoreAvailable,
                                ),
                            )
                        },
                        existingDoodle = savedDoodle == true,
                        autoDoodle = doodleAvailable && hasCameraPermission && !mainUiState.isWaitingForTap &&
                            savedDoodle == false && arUiState.surfaceOutline.size < 6 && !arUiState.outline.active,
                        onDoodleMode = {
                            if (!mainUiState.isWaitingForTap) {
                                if (hasCameraPermission) {
                                    // The same arming as the Doodle tool: clear the last capture, drop any outline (both
                                    // own the screen's taps), then start.
                                    arViewModel.clearCaptureForRetry()
                                    arViewModel.cancelOutline()
                                    arViewModel.prepareCloseRangeBackend()
                                    mainViewModel.startDoodleCapture()
                                } else {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                                }
                            }
                        },
                        onAreaMode = {
                            if (mainUiState.isWaitingForTap) mainViewModel.cancelTapMode()
                            if (!arUiState.outline.active) arViewModel.startOutline()
                        },
                        // Picture and Paint are not capture stages: tapping one ends a running Doodle or Edges capture.
                        onLeavePlace = {
                            if (mainUiState.isWaitingForTap) mainViewModel.cancelTapMode()
                            if (arUiState.outline.active) arViewModel.cancelOutline()
                        },
                    )
                    // Drawn after the stage chrome, which would otherwise sit over its buttons.
                    val tutorialsDone by mainViewModel.completedTutorials.collectAsState()
                    val tutorialsRead by mainViewModel.completedTutorialsLoaded.collectAsState()
                    val linkWanted = showJoinScanner || (hostQr != null && coopState is CoopSessionState.WaitingForGuest)
                    if (linkWanted && tutorialsRead && LINK_INTRO_KEY !in tutorialsDone) {
                        LinkIntro(onDone = { mainViewModel.markTutorialCompletePersistent(LINK_INTRO_KEY) })
                    }
                    // One-time instructions, never over another popup or a running capture.
                    val covered = showLibrary || showSettings || firstRunStage != FirstRunStage.NONE || linkWanted ||
                        showFirstRunPhotoExplainer || editorUiState.pendingReplaceUri != null || showStencilLayers ||
                        askWallPhotoAsCleanWall || showSaveDialog || dashboardUiState.showNewProjectDialog ||
                        pendingCrashReport != null || pendingUpdate != null || mainUiState.isTouchLocked
                    // Step specks are sized for the wall, when the picture's width there is known.
                    LaunchedEffect(designSizeMeters, editorUiState.editorMode, arUiState.isAnchorEstablished) {
                        editorViewModel.setStepWallWidth(
                            designSizeMeters?.first?.takeIf {
                                editorUiState.editorMode == EditorMode.AR && arUiState.isAnchorEstablished
                            }
                        )
                    }
                    // A time-lapse is marked at each coat: whenever the coat on the wall changes, and at the start.
                    val coatMarker = editorUiState.stepPlan?.takeIf { editorUiState.stepsShowing && !editorUiState.linesDue }
                        ?.let { TimelapseMarker.coat(it.current, editorUiState.stepSwatches) }
                    LaunchedEffect(coatMarker, timelapseMode != null) {
                        if (coatMarker != null && timelapseMode != null) timelapse.mark(coatMarker)
                    }
                    // Outside Trace, Freeze and Learning are never on together, however either was reached.
                    LaunchedEffect(editorUiState.freezeOffered, mainUiState.isTouchLocked) {
                        if (!editorUiState.freezeOffered && mainUiState.isTouchLocked) {
                            mainViewModel.setTouchLocked(false)
                        }
                    }
                    // The painted grid, read only while Learning shows a coat, on the phone that
                    // tracks the paint: a covered coat moves on by itself.
                    val watchCover = editorUiState.stepsShowing && editorUiState.editorMode == EditorMode.AR &&
                        arUiState.isAnchorEstablished && arUiState.coopRole != CoopRole.GUEST &&
                        editorUiState.stepPlan?.let { it.current < editorUiState.stepSwatches.size } == true
                    LaunchedEffect(watchCover) {
                        while (watchCover) {
                            editorViewModel.checkStepCover(withContext(Dispatchers.IO) { arViewModel.paintCells() })
                            kotlinx.coroutines.delay(STEP_COVER_POLL_MS)
                        }
                    }
                    // Following the current stroke, on the camera phone: the engine reads the wall at these
                    // points, and the stroke moves on when it has been seen drawn.
                    val probes = editorUiState.stepProbes.takeIf {
                        editorUiState.editorMode == EditorMode.AR && arUiState.isAnchorEstablished &&
                            arUiState.coopRole != CoopRole.GUEST && !covered
                    }
                    LaunchedEffect(probes) {
                        arViewModel.setStrokeProbes(probes?.uv ?: FloatArray(0), probes?.id ?: 0)
                        while (probes != null) {
                            kotlinx.coroutines.delay(STROKE_POLL_MS)
                            editorViewModel.onStrokeReading(
                                withContext(Dispatchers.IO) { arViewModel.strokeProbes() }
                            )
                        }
                    }
                    // A phone that joins gets the plan; a hand phone that left keeps its own.
                    val linked = arUiState.coopSessionState is CoopSessionState.Connected
                    LaunchedEffect(linked, arUiState.coopRole) {
                        if (linked && arUiState.coopRole == CoopRole.HOST) editorViewModel.onPeerJoined()
                        if (arUiState.coopRole == CoopRole.NONE) editorViewModel.forgetStepPeer()
                    }
                    // Before the base coat, which with Cover under paints nearly the whole Doodle.
                    if (editorUiState.stepWarningDue && !covered) {
                        com.hereliesaz.graffitixr.design.components.GxrPopup(
                            title = stringResource(DesignR.string.steps_button),
                            confirmLabel = stringResource(DesignR.string.steps_start),
                            onConfirm = { editorViewModel.onStepWarningSeen() },
                            onDismiss = { editorViewModel.closeSteps() },
                            confirmHelp = HelpTopic.STEP_START,
                            dismissLabel = strings.common.cancel,
                        ) {
                            val plan = editorUiState.stepPlan
                            if (plan != null) {
                                androidx.compose.foundation.layout.Column(
                                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                                ) {
                                    if (plan.paintsUnder) {
                                        com.hereliesaz.graffitixr.design.components.GxrDialogText(
                                            stringResource(DesignR.string.steps_warning)
                                        )
                                    }
                                    com.hereliesaz.graffitixr.design.convey.StepStart(
                                        colours = plan.colours.takeIf {
                                            plan.source == StepSource.TONES && (editorUiState.stepColourful || it)
                                        },
                                        onColours = { editorViewModel.onStepColours(it) },
                                        swatches = editorUiState.stepSwatches,
                                        paint = stepBarPaint(
                                            editorUiState,
                                            designSizeMeters?.first?.takeIf {
                                                editorUiState.editorMode == EditorMode.AR && arUiState.isAnchorEstablished
                                            },
                                            arUiState.isImperialUnits,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    val practice = practiceRead
                    if (practice != null && !covered && tutorialsRead) {
                        if (PRACTICE_RESULT_KEY in tutorialsDone) {
                            practiceRead = null
                        } else {
                            OneTimePopup(
                                stringResource(DesignR.string.nav_grid),
                                stringResource(if (practice) DesignR.string.hint_practice else DesignR.string.hint_unread),
                            ) {
                                mainViewModel.markTutorialCompletePersistent(PRACTICE_RESULT_KEY)
                                practiceRead = null
                            }
                        }
                    }
                    InstructionPopup(
                        nextInstruction(
                            stage = com.hereliesaz.graffitixr.common.model.StageRules.stageFor(
                                editorUiState.editorMode,
                                editorUiState.design != null,
                                editorUiState.modeAdjustments[EditorMode.AR]?.isTransformLocked == true,
                            ),
                            hasPicture = editorUiState.design != null,
                            hasDoodle = savedDoodle == true,
                            busy = covered || !tutorialsRead || practice != null || chromePrompt ||
                                editorUiState.stepWarningDue ||
                                mainUiState.isWaitingForTap || mainUiState.isCapturingDoodle ||
                                mainUiState.isConfirmingDoodle || arUiState.outline.active,
                            completed = tutorialsDone,
                            steps = editorUiState.stepsShowing,
                        ),
                        onSeen = { mainViewModel.markTutorialCompletePersistent(it.key) },
                    )
                }

                // In the active AR editor, block touches while the proximity sensor is covered
                // (pocket, jacket). EditorUiState defaults to AR even on the project library, so
                // the current navigation route must also be AR before this can intercept input.
                val proximityLockActive = currentRoute == EditorMode.AR.name &&
                    editorUiState.editorMode == EditorMode.AR && !showSettings
                val sensorCovered =
                    rememberProximityCovered(enabled = proximityLockActive || timelapseMode != null)
                val pocketed = proximityLockActive && sensorCovered
                // Pocketed or covered: the time-lapse takes no frames until it is out again.
                LaunchedEffect(sensorCovered, timelapseMode) { timelapse.covered = sensorCovered }
                // Nobody can see a screen in a pocket: after a few seconds covered it goes to minimum.
                var pocketDimmed by remember { mutableStateOf(false) }
                LaunchedEffect(pocketed) {
                    if (pocketed) {
                        delay(POCKET_DIM_DELAY_MS)
                        pocketDimmed = true
                    } else {
                        pocketDimmed = false
                    }
                }
                val markingFirstWall = firstRunStage != FirstRunStage.NONE

                // Full resolution while the phone stands still. The Link host is the tripod phone.
                SteadyPhoneEffect(
                    enabled = editorUiState.design?.originalUri != null && !showLibrary,
                    mounted = arUiState.coopRole == CoopRole.HOST,
                    onSteady = editorViewModel::setSteady,
                )

                LaunchedEffect(
                    mainUiState.isTouchLocked, editorUiState.editorMode, arUiState.batteryTier,
                    showLibrary, markingFirstWall, pocketDimmed, sunlight,
                ) {
                    val params = window.attributes
                    // Awake for as long as the artist works from the screen: AR and Overlay are watched
                    // through the camera hands-off for minutes while spraying, Trace is a lightbox, and a
                    // touch lock is being worked over. Never on the Library (see keepScreenAwake).
                    val keepAwake = keepScreenAwake(
                        editorUiState.editorMode, showLibrary, mainUiState.isTouchLocked, markingFirstWall,
                    )
                    params.screenBrightness = screenBrightnessOverride(
                        editorUiState.editorMode, showLibrary, mainUiState.isTouchLocked,
                        pocketDimmed, sunlight, arUiState.batteryTier,
                    ) ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    window.attributes = params
                    if (keepAwake) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    // Freeze hides the system bars so the whole screen is tracing surface and a
                    // resting hand can't pull down the notification shade or hit a nav gesture. The
                    // bars still swipe in transiently (then re-hide) so the user is never trapped.
                    // Any other state shows them normally.
                    // Freeze also holds the orientation it was frozen in: a phone taped to a wall or
                    // laid on paper must not rotate the tracing out from under the artist. Unlock
                    // goes back to the app's portrait.
                    requestedOrientation = if (mainUiState.isTouchLocked) {
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
                    } else {
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                    val insets = WindowInsetsControllerCompat(window, window.decorView)
                    if (mainUiState.isTouchLocked) {
                        insets.systemBarsBehavior =
                            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        insets.hide(WindowInsetsCompat.Type.systemBars())
                    } else {
                        insets.show(WindowInsetsCompat.Type.systemBars())
                    }
                }

                // Freeze, unfreeze, lock and loss are felt, not only shown.
                var frozenBefore by remember { mutableStateOf(mainUiState.isTouchLocked) }
                LaunchedEffect(mainUiState.isTouchLocked) {
                    if (mainUiState.isTouchLocked != frozenBefore) {
                        frozenBefore = mainUiState.isTouchLocked
                        window.decorView.buzz(good = true)
                    }
                }
                val inArRoute = currentRoute == EditorMode.AR.name
                val wallLocked = arUiState.isAnchorEstablished && isWallLocked(arUiState)
                var lockAnnounced by remember { mutableStateOf(false) }
                LaunchedEffect(wallLocked, inArRoute) {
                    if (!inArRoute) {
                        lockAnnounced = false
                    } else if (wallLocked && !lockAnnounced) {
                        lockAnnounced = true
                        window.decorView.buzz(good = true)
                    } else if (!wallLocked && lockAnnounced) {
                        delay(LOCK_LOSS_SETTLE_MS) // a one-frame miss is not a loss
                        lockAnnounced = false
                        window.decorView.buzz(good = false)
                    }
                }

                // What a Doodle is, said once: the first time capture is armed outside the first-run walkthrough
                // (which teaches it by having the artist draw one).
                val tutorialsSeen by mainViewModel.completedTutorials.collectAsState()
                val tutorialsLoaded by mainViewModel.completedTutorialsLoaded.collectAsState()
                if (mainUiState.isWaitingForTap && tutorialsLoaded && !markingFirstWall && practiceRead == null &&
                    DOODLE_EXPLAINER_KEY !in tutorialsSeen
                ) {
                    val seen = { mainViewModel.markTutorialCompletePersistent(DOODLE_EXPLAINER_KEY) }
                    com.hereliesaz.graffitixr.design.components.GxrPopup(
                        confirmHelp = HelpTopic.CLOSE,
                        title = stringResource(DesignR.string.nav_grid),
                        confirmLabel = stringResource(DesignR.string.done_button),
                        onConfirm = seen,
                        onDismiss = seen,
                    ) {
                        com.hereliesaz.graffitixr.design.components.GxrDialogText(stringResource(DesignR.string.doodle_creation_text))
                    }
                }

                // Share project: the archive is written by then; hand it to the system's share sheet.
                LaunchedEffect(editorUiState.shareProjectUri) {
                    val uri = editorUiState.shareProjectUri ?: return@LaunchedEffect
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("application/zip")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(null, uri)
                    runCatching { startActivity(Intent.createChooser(send, null)) }
                        .onFailure {
                            com.hereliesaz.graffitixr.design.feedback.HudMessages.show(getString(DesignR.string.msg_share_failed), long = true, error = true)
                        }
                    editorViewModel.onShareProjectUriConsumed()
                }

                // Trace ▸ Freeze: absorb EVERY pointer event above the (now folded) rail so nothing
                // responds — including the rail's app-icon unfold tap, which would otherwise bring the
                // rail back. Drawn as the last sibling in the theme Surface, so it sits on top of the
                // host layout and the rail it renders. Unlock stays volume-key only (key events don't
                // go through this), matching the existing touch lock.
                // Frozen is not here: its own overlay (TouchLockOverlay, lower in the tree) takes the touches, and a
                // blanket layer above it would starve it of the curtain, opacity and rapid-touch gestures.
                if (proximityLockActive && pocketed) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent().changes.forEach { it.consume() }
                                    }
                                }
                            }
                    )
                }

                // "?": tap it, then tap anything to learn what it does. Drawn last, over every screen.
                if (!mainUiState.isTouchLocked) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) {
                        HelpToggle(help, Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp))
                        com.hereliesaz.graffitixr.design.components.SidewaysLayer {
                            val helpDensity = LocalDensity.current
                            Box(
                                Modifier.align(Alignment.TopCenter)
                                    .padding(top = 56.dp, start = 16.dp, end = 16.dp)
                                    .onSizeChanged { hudHelpHeight = with(helpDensity) { it.height.toDp() } },
                            ) { HelpCard(help, Modifier) }
                        }
                    }
                }
                LaunchedEffect(mainUiState.isTouchLocked) { if (mainUiState.isTouchLocked && help.on) help.toggle() }
                }
                }
            }
        }
    }

    /**
     * True while the proximity sensor reads covered, when [enabled]. Listens only while enabled; a
     * device without the sensor always reads uncovered.
     */
    @Composable
    private fun rememberProximityCovered(enabled: Boolean): Boolean {
        var covered by remember { mutableStateOf(false) }
        DisposableEffect(enabled) {
            val sm = getSystemService(android.content.Context.SENSOR_SERVICE) as? android.hardware.SensorManager
            val sensor = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY)
            if (!enabled || sm == null || sensor == null) {
                covered = false
                return@DisposableEffect onDispose {}
            }
            val listener = object : android.hardware.SensorEventListener {
                override fun onSensorChanged(event: android.hardware.SensorEvent) {
                    // Many sensors are binary (0 or their maximum range); near is under both the
                    // range and a few centimetres.
                    val d = event.values.firstOrNull() ?: return
                    covered = d < minOf(sensor.maximumRange, PROXIMITY_NEAR_CM)
                }
                override fun onAccuracyChanged(s: android.hardware.Sensor?, accuracy: Int) = Unit
            }
            sm.registerListener(listener, sensor, android.hardware.SensorManager.SENSOR_DELAY_NORMAL)
            onDispose {
                sm.unregisterListener(listener)
                covered = false
            }
        }
        return covered
    }

    @Composable
    private fun EditorOverlay(
        viewModel: EditorViewModel,
        mainUiState: MainUiState,
        strings: AppStrings,
        topClearance: androidx.compose.ui.unit.Dp,
    ) {
        val uiState by viewModel.uiState.collectAsState()
        EditorUi(
            actions = viewModel,
            uiState = uiState,
            isTouchLocked = mainUiState.isTouchLocked,
            strings = strings,
            isCapturingDoodle = mainUiState.isCapturingDoodle,
            topClearance = topClearance,
        )
    }

    override fun onStop() {
        // Backgrounded, the screen off, or about to be recreated: the video is finished now.
        timelapse.stop(TimelapseStop.BACKGROUND)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        hasCameraPermission = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroy() {
        super.onDestroy()
        liveInstances.decrementAndGet()
        // The teardown saves the session's map, paint and grown Doodle before it closes ARCore; the
        // engine is destroyed only once that save has run (destroying it first made the save read a
        // null engine and write nothing), and only if no new Activity has started using it meanwhile.
        val teardown = arViewModel.destroyArSession()
        if (isFinishing) {
            teardown.invokeOnCompletion { if (liveInstances.get() == 0) slamManager.destroy() }
        }
    }

    private fun ToolsScope.ConfigureRailItems(
        mainViewModel: MainViewModel,
        editorViewModel: EditorViewModel,
        arViewModel: ArViewModel,
        dashboardViewModel: DashboardViewModel,
        context: android.content.Context,
        overlayPicker: androidx.activity.compose.ManagedActivityResultLauncher<PickVisualMediaRequest, android.net.Uri?>,
        backgroundPicker: androidx.activity.compose.ManagedActivityResultLauncher<PickVisualMediaRequest, android.net.Uri?>,
        editorUiState: EditorUiState,
        arUiState: ArUiState,
        strings: AppStrings,
        navItemColor: Color = Color.White,
        showLibrary: Boolean,
        coopState: CoopSessionState = CoopSessionState.Idle,
        isTouchLocked: Boolean,
        isWaitingForTap: Boolean = false,
        isCapturingDoodle: Boolean = false,
        isConfirmingDoodle: Boolean = false,
        /** Whether this project has a saved Doodle; null while unknown. */
        savedDoodle: Boolean? = null,
        isOverlayGyroActive: Boolean = false,
        onShowJoinScanner: () -> Unit = {},
        onManageStencilLayers: () -> Unit = {},
        onWallPhoto: () -> Unit = {},
        onLoadRequested: () -> Unit,
        onExportRequested: () -> Unit,
        timelapseOffered: Boolean = false,
        timelapseRecording: Boolean = false,
        onToggleTimelapse: () -> Unit = {},
    ) {
        val navStrings = strings.nav
        val arRailPolicy = arRailBackendPolicy(
            arCoreAvailabilityResolved = arUiState.isArCoreAvailabilityResolved,
            arCoreAvailable = arUiState.isArCoreAvailable,
            sphereSlamAvailabilityResolved = arUiState.isSphereSlamAvailabilityResolved,
            sphereSlamAvailable = arUiState.isSphereSlamAvailable,
        )
        val requestPermissions = {
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
        }

        val isDesignMode = editorUiState.editorMode == EditorMode.DESIGN
        // The Edit tools all act on the picture, so without one there is nothing for them to do.
        val noPicture = editorUiState.design == null

        // Items are always registered, and disabled on the library screen so the Tools menu leaves
        // them out there.

        // 1. DESIGN (TOP) — the layer workspace itself, promoted to the top slot Open used to
        // occupy. Tapping it routes straight into DESIGN mode (opacity/brightness/contrast/
        // saturation edit the layer itself, per EditorViewModel.dispatchModeAdjustIfInMode);
        // expanding it reveals Open (the action that used to sit here on its own) and the
        // per-design Adjust folder as sub-items, so "start a design" and "adjust it" live under
        // one folder instead of two unrelated top-level entries.
        //
        // expandWhen forces this open whenever the user is actually IN Design mode (matching
        // each mode folder's expandWhen pattern below) — landing here via "New Project" / "Load" /
        // the AR-stall fallback all navigate directly, never through a rail tap, so without this
        // the host stayed collapsed and both Open and the guidance callout that points at it
        // ("Tap 'Open' to add your first layer") were unreachable/invisible on a first run.
        // No Design folder: its entries stand on their own, and Stencil is offered in every mode.
        // Open — opens an image picker so the chosen image lands as a new layer, staying in the
            // current mode (the layer is shared across every mode). Only ensures a project exists
            // first, since onAddLayer silently no-ops without one.
            azRailHostItem(
                id = "item.open",
                help = HelpTopic.OPEN,
                text = navStrings.open,
                disabled = showLibrary,
                onClick = {
                    if (editorUiState.projectId == null) dashboardViewModel.createAndOpenProject()
                    overlayPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            )
            // The stencil item owns the sheet-visibility manager, never stencil generation.
            // Without a stencil loaded, it opens the separate Stencil Artist app: its Play listing for a Play install, else its project page.
            azRailHostItem(
                id = "design.stencil",
                help = HelpTopic.STENCIL,
                text = navStrings.stencil,
                disabled = showLibrary,
                onClick = {
                    if (editorUiState.design?.isStencil == true) {
                        onManageStencilLayers()
                    } else if (giftOpen(context)) {
                        stencilOffer = true
                    } else {
                        // The picture the user chose goes to Stencil Artist; the finished Graffux project (.fux) comes back
                        // as a Graffux .fux (incomingFuxUri), which opens as a new project with every layer.
                        StencilArtistLink.sendImage(
                            context,
                            editorUiState.design?.uri,
                            (context as? androidx.activity.ComponentActivity)?.lifecycleScope,
                        )
                    }
                },
            )
            // Edit ▸ the per-design controls. Every one of these drives an EditorViewModel action
            // that was already implemented and tested but had no way to be invoked: the layer list had
            // no opener (so add-a-layer was one-way — nothing could remove, rename, reorder or hide
            // one), the adjust and colour-balance panels had no toggle outside a Mode, and per-layer
            // invert had no control at all.
            azRailHostItem(
                id = "host.design",
                help = HelpTopic.MORE,
                text = navStrings.edit,
                disabled = showLibrary,
            )
            azRailSubItem(
                id = "design.adjust", hostId = railHostOf("design.adjust"), text = navStrings.adjust,
                help = HelpTopic.ADJUST,
                disabled = noPicture,
                onClick = { editorViewModel.onAdjustClicked() },
            )
            azRailSubItem(
                id = "design.balance", hostId = railHostOf("design.balance"), text = navStrings.balance,
                help = HelpTopic.ADJUST,
                disabled = noPicture,
                onClick = { editorViewModel.onBalanceClicked() },
            )
            azRailSubItem(
                id = "design.invert", hostId = railHostOf("design.invert"), text = navStrings.invert,
                help = HelpTopic.INVERT,
                disabled = noPicture,
                onClick = { editorViewModel.onToggleInvert() },
            )
            azRailSubItem(
                id = "design.blend", hostId = railHostOf("design.blend"), text = navStrings.blend,
                help = HelpTopic.BLEND,
                disabled = noPicture,
                onClick = { editorViewModel.onCycleBlendMode() },
            )
            azRailSubItem(
                id = "design.outline", hostId = railHostOf("design.outline"), text = navStrings.outline,
                help = HelpTopic.LINES,
                disabled = noPicture,
                onClick = { editorViewModel.onToggleOutline() },
            )
            azRailSubItem(
                id = "design.isolate", hostId = railHostOf("design.isolate"), text = navStrings.isolate,
                help = HelpTopic.ISOLATE,
                disabled = noPicture,
                onClick = { editorViewModel.onToggleSubjectIsolation() },
            )
            // Layer.isImageLocked gates whether taps/gestures reach the design image at all (see
            // MainScreen.kt's pointerInput guards) — distinct from a mode's isTransformLocked, which
            // only blocks pan/zoom/rotate. toggleImageLock() was implemented and tested but had no
            // rail entry, so it could never actually be reached from the UI.
            azRailSubItem(
                id = "design.lock", hostId = railHostOf("design.lock"), text = strings.editor.lock,
                help = HelpTopic.IMAGE_LOCK,
                disabled = noPicture,
                onClick = { editorViewModel.toggleImageLock() },
            )

            

            // MODES — each mode is its own top-level, pink-outlined folder (the former "Modes"
            // container folder has been removed; the modes were lifted out of it). Tapping a mode
            // navigates into it via `route`; the mode's TOOLS are registered only while it is active,
            // and expandWhen opens the folder on entry so those tools are reachable. Each mode's
            // ARCore is no longer the reachability gate: unsupported devices use the standalone
            // CameraX + SphereSLAM wall tracker.
            val showArModeEntry = true
            if (showArModeEntry) {
                // AR navigates to AR mode and contains its tools.
                azRailHostItem(
                    id = "mode.ar",
                    help = HelpTopic.AR,
                    text = navStrings.arMode,
                    route = EditorMode.AR.name,
                    disabled = showLibrary,
                )
                // Target capture — only meaningful while in AR mode.
                if (editorUiState.editorMode == EditorMode.AR) {
                    // Target button is a toggle: selected (cyan) means screen taps create the target;
                    // tapping it again cancels. After a target is accepted it deselects, so making
                    // another target requires re-selecting this button. Both backends share this
                    // capture flow; in standalone the current target keeps tracking until the new
                    // one is saved. A standalone co-op guest keeps the session's frame: no Target.
                    // Omit the Target button entirely when the backend can't support it (don't show a
                    // disabled, reason-labelled button): if it can't act, it isn't on the rail.
                    val standaloneGuest =
                        arRailPolicy.standalone && arUiState.coopRole == CoopRole.GUEST
                    if (arRailPolicy.doodleRailEnabled && !standaloneGuest) azRailSubItem(
                        id = "doodle.create",
                        hostId = railHostOf("doodle.create"),
                        help = HelpTopic.DOODLE,
                        text = navStrings.grid,
                        // Not while a confirmed target is still saving: a second capture would race it.
                        disabled = showLibrary || isConfirmingDoodle,
                        onClick = {
                            if (isWaitingForTap) {
                                mainViewModel.cancelTapMode()
                            } else if (hasCameraPermission) {
                                // Clear any previous capture (tempCaptureBitmap etc.) BEFORE re-arming.
                                // Without this, re-arming Target after a successful capture left the old
                                // bitmap/wall-plane in ArUiState; the review-effect saw it was still
                                // non-null and jumped straight to Review with the stale photo — an artist
                                // confirming it would register an old target against a freshly-established
                                // anchor.
                                arViewModel.clearCaptureForRetry()
                                // Target and Measure both own screen taps; only one at a time.
                                arViewModel.cancelOutline()
                                // Close up or over a tabletop, an ARCore phone switches to the standalone tracker first.
                                arViewModel.prepareCloseRangeBackend()
                                mainViewModel.startDoodleCapture()
                            } else {
                                requestPermissions()
                            }
                        },
                    )
                    // Flashlight — illuminate the wall in low light while tracking.
                    azRailSubItem(
                        id = "mode.ar.light",
                        hostId = railHostOf("mode.ar.light"),
                        help = HelpTopic.FLASHLIGHT,
                        text = navStrings.light,
                        disabled = showLibrary,
                        onClick = { arViewModel.toggleFlashlight() },
                    )
                    // Sunlight: full screen brightness to read the overlay outdoors.
                    azRailSubItem(
                        id = "mode.ar.sun",
                        hostId = railHostOf("mode.ar.sun"),
                        help = HelpTopic.SUNLIGHT,
                        text = navStrings.sunlight,
                        disabled = showLibrary,
                        onClick = {
                            sunlight = !sunlight
                            context.getSharedPreferences("graffitixr_ui", android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean("sunlight", sunlight).apply()
                        },
                    )
                    // Freeze in AR, as in Trace: the whole touchscreen locked while painting, so a
                    // hand, a sleeve or a pocket can't drag the design, switch modes or re-capture.
                    if (editorUiState.freezeOffered) azRailSubItem(
                        id = "mode.ar.freeze",
                        hostId = railHostOf("mode.ar.freeze"),
                        help = HelpTopic.FREEZE,
                        text = strings.editor.freeze,
                        disabled = showLibrary,
                        onClick = {
                            val freezing = !isTouchLocked
                            mainViewModel.setTouchLocked(freezing)
                            if (freezing) editorViewModel.onDismissPanel()
                        },
                    )
                    // Outline — aim the crosshair at each corner of the wall or canvas and press the
                    // capture button. Needs the anchor's wall frame and the ARCore backend: standalone
                    // has no wall-plane path yet, and must offer one only for physically metric targets
                    // (SPHERESLAM_TODO §3). Hidden while a capture is under review; while it waits for its tap the Edges
                    // chip is the way over (its action cancels the tap mode first).
                    if (
                        edgesAvailable(
                            anchored = arUiState.isAnchorEstablished,
                            measureAvailable = arUiState.measureAvailable,
                            savedDoodle = savedDoodle,
                            savedEdges = arUiState.surfaceOutline.size >= 6,
                            outlining = arUiState.outline.active,
                            guest = arUiState.coopRole == CoopRole.GUEST,
                        ) &&
                        !arRailPolicy.standalone && (!isCapturingDoodle || isWaitingForTap)
                    ) azRailSubItem(
                        id = "mode.ar.outline",
                        hostId = railHostOf("mode.ar.outline"),
                        help = HelpTopic.EDGES,
                        text = navStrings.surfaceOutline,
                        disabled = showLibrary,
                        onClick = {
                            if (isWaitingForTap) mainViewModel.cancelTapMode()
                            if (arUiState.outline.active) arViewModel.cancelOutline() else arViewModel.startOutline()
                        },
                    )
                    if (timelapseOffered) azRailSubItem(
                        id = "mode.ar.timelapse",
                        hostId = railHostOf("mode.ar.timelapse"),
                        help = HelpTopic.TIMELAPSE,
                        text = if (timelapseRecording) navStrings.timelapseStop else navStrings.timelapse,
                        disabled = showLibrary,
                        onClick = onToggleTimelapse,
                    )
                    // Align — fit the design to paint already on the wall (ArViewModel.alignToPaint).
                    azRailSubItem(
                        id = "mode.ar.magic",
                        hostId = railHostOf("mode.ar.magic"),
                        help = HelpTopic.ALIGN,
                        text = navStrings.magic,
                        // Standalone's Doodle is a centred page frame, which the paint match
                        // cannot fit (MobileGS::autoFitDesign refuses it), so Align is off there.
                        // With no visible design there is nothing to align (native may still hold the
                        // last one registered).
                        disabled = showLibrary || arUiState.sphereSlamRuntimeStatus.mode ==
                            com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.STANDALONE ||
                            editorUiState.design?.let { it.isVisible && it.bitmap != null } != true,
                        onClick = {
                            // Fit the design to paint already on the wall, or say that nothing
                            // matched. Never a resize to a guess, never a tone change.
                            if (!editorViewModel.arPlacementLocked()) {
                                // The fit is relative to the placement at the tap; moved since, it is
                                // dropped. Only the spatial fields count: a tone edit moves nothing, and
                                // a pin is answered below with the locked notice.
                                // No entry yet is the default placement, which a first tone edit creates.
                                fun placement() = (editorViewModel.uiState.value.modeAdjustments[EditorMode.AR]
                                    ?: com.hereliesaz.graffitixr.common.model.ModeAdjustment())
                                    .let { listOf(it.offsetX, it.offsetY, it.scale, it.rotation, it.rotationX, it.rotationY) }
                                val placedAtTap = placement()
                                arViewModel.alignToPaint { fit, notReady ->
                                    if (placement() != placedAtTap && !editorViewModel.arPlacementLocked()) return@alignToPaint
                                    val applied = fit != null &&
                                        editorViewModel.applyArFit(fit.dx, fit.dy, fit.dThetaRad, fit.scale)
                                    // Pinned while matching: the locked notice, not a success.
                                    if (!applied && fit != null && editorViewModel.arPlacementLocked()) return@alignToPaint
                                    val msg = when {
                                        applied -> DesignR.string.align_done_paint
                                        notReady -> DesignR.string.align_not_ready
                                        else -> DesignR.string.align_unavailable
                                    }
                                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(context.getString(msg), long = false)
                                }
                            }
                        },
                    )
                    // Co-op requires an explicit shared coordinate frame. Protocol v3 now supplies
                    // that host wall-frame/backend/scale contract for both ARCore and standalone.
                    // The policy still gates unresolved capability; incompatible peers are rejected
                    // during handshake rather than silently combining unrelated wall/page frames.
                    val coopBackendBlocked = !arRailPolicy.coopCalibrationAvailable
                    val coopHostReady = coopHostReady(
                        policy = arRailPolicy,
                        arCoreAnchorEstablished = arUiState.isAnchorEstablished,
                        arCorePointCount = arUiState.splatCount,
                        // A URI is only durable intent; native KPM registration proves the
                        // current page can actually be shared without freezing stale geometry.
                        standaloneReferenceRegistered = arUiState.isSphereSlamReferenceRegistered,
                    )
                    val coopContainerBlocked =
                        coopBackendBlocked && arUiState.coopRole == CoopRole.NONE
                    // Omit the whole Coop group when the backend can't support it (don't show a disabled,
                    // reason-labelled host): if it can't act, it isn't on the rail.
                    if (!coopContainerBlocked) {
                        azRailSubHostItem(
                            id = "coop",
                            hostId = railHostOf("coop"),
                            help = HelpTopic.MORE,
                            text = navStrings.coop,
                            disabled = showLibrary,
                        )
                        azRailSubItem(
                            id = "coop.host", hostId = railHostOf("coop.host"), text = navStrings.hostCoop,
                            help = HelpTopic.COOP_HOST,
                            disabled = showLibrary || coopBackendBlocked ||
                                (!coopHostReady && arUiState.coopRole != CoopRole.HOST),
                            onClick = { if (arUiState.coopRole != CoopRole.HOST) arViewModel.startHosting() },
                        )
                        azRailSubItem(
                            id = "coop.join", hostId = railHostOf("coop.join"), text = navStrings.joinCoop,
                            help = HelpTopic.COOP_JOIN,
                            disabled = showLibrary || coopBackendBlocked,
                            onClick = {
                                if (arUiState.coopRole != CoopRole.GUEST) {
                                    if (hasCameraPermission) onShowJoinScanner() else requestPermissions()
                                }
                            },
                        )
                    }
                    // View-only Link has nothing to switch to.
                    if (arUiState.coopRole == CoopRole.GUEST && arUiState.linkContributeEnabled) {
                        val linkViews = listOf(navStrings.linkViewOwn, navStrings.linkViewTripod)
                        azRailSubCycler(
                            id = "coop.view",
                            hostId = railHostOf("coop.view"),
                            help = HelpTopic.COOP_VIEW,
                            options = linkViews,
                            selectedOption = linkViews[if (arUiState.tripodView) 1 else 0],
                            disabled = showLibrary,
                            onClick = { arViewModel.toggleTripodView() },
                        )
                    }
                    if (arUiState.coopRole != CoopRole.NONE) {
                        azRailSubItem(
                            id = "coop.leave",
                            hostId = railHostOf("coop.leave"),
                            help = HelpTopic.COOP_LEAVE,
                            text = navStrings.leaveCoop,
                            disabled = showLibrary,
                            onClick = { arViewModel.leaveSession() },
                        )
                    }
                }
            }

            // Overlay is a fallback, not a stage: offered only when AR cannot track or Overlay is already on.
            if (editorUiState.editorMode == EditorMode.OVERLAY || arUiState.offersOverlay) {
            azRailHostItem(
                id = "mode.overlay",
                help = HelpTopic.OVERLAY,
                text = navStrings.overlay,
                route = EditorMode.OVERLAY.name,
                disabled = showLibrary,
            )
            // Flashlight — illuminate the wall in low light while overlaying.
            if (editorUiState.editorMode == EditorMode.OVERLAY) {
                azRailSubItem(
                    id = "mode.overlay.light",
                    hostId = railHostOf("mode.overlay.light"),
                    help = HelpTopic.FLASHLIGHT,
                    text = navStrings.light,
                    disabled = showLibrary,
                    onClick = { arViewModel.toggleFlashlight() },
                )
                azRailSubItem(
                    id = "mode.overlay.lock",
                    hostId = railHostOf("mode.overlay.lock"),
                    help = HelpTopic.IMAGE_LOCK,
                    text = strings.editor.lock,
                    disabled = showLibrary,
                    onClick = { editorViewModel.onToggleModeTransformLocked(EditorMode.OVERLAY) },
                )
                // Gyro — tripod stabilisation: pins the drawn design to the wall against tiny
                // vibrations using the rotation sensor (OverlayGyroStabilizer, mounted in MainScreen).
                // Toggling on captures the current orientation as the reference; off releases it.
                azRailSubItem(
                    id = "mode.overlay.gyro",
                    hostId = railHostOf("mode.overlay.gyro"),
                    help = HelpTopic.GYRO,
                    text = navStrings.gyro,
                    disabled = showLibrary,
                    // Gyro stabilises the camera view, so without the camera there is nothing to
                    // stabilise: ask for the permission instead of lighting a toggle that does nothing
                    // (and that used to start by itself the moment the permission was granted).
                    onClick = {
                        if (hasCameraPermission) mainViewModel.toggleOverlayGyro(cameraShowing = true)
                        else requestPermissions()
                    },
                )
                if (timelapseOffered) azRailSubItem(
                    id = "mode.overlay.timelapse",
                    hostId = railHostOf("mode.overlay.timelapse"),
                    help = HelpTopic.TIMELAPSE,
                    text = if (timelapseRecording) navStrings.timelapseStop else navStrings.timelapse,
                    disabled = showLibrary,
                    onClick = onToggleTimelapse,
                )
            }

            // Mockup ▸ Wall ▸ { Photo (take a photo), File (pick an image) }
            // Its tools are registered only while Mockup is the active mode, matching AR and Overlay
            // above. They used to be registered unconditionally, so an artist lining up a wall in AR
            // was carrying a Wall ▸ Photo/File/Clear folder and a Mockup Lock that could not act on
            // anything they were looking at. Tapping Mockup routes into the mode, so the tools are one
            // tap away rather than gone.
            }

            azRailHostItem(
                id = "mode.mockup",
                help = HelpTopic.MOCKUP,
                text = navStrings.mockup,
                route = EditorMode.MOCKUP.name,
                disabled = showLibrary,
            )
            if (editorUiState.editorMode == EditorMode.MOCKUP) {
                azRailSubHostItem(id = "mockup.wall", hostId = railHostOf("mockup.wall"), help = HelpTopic.MORE, text = navStrings.wall, disabled = showLibrary)
                azRailSubItem(
                    id = "wall.photo",
                    hostId = railHostOf("wall.photo"),
                    help = HelpTopic.WALL_PHOTO,
                    text = navStrings.photo,
                    disabled = showLibrary,
                    onClick = { onWallPhoto() },
                )
                azRailSubItem(
                    id = "wall.file",
                    hostId = railHostOf("wall.file"),
                    help = HelpTopic.WALL_FILE,
                    text = navStrings.file,
                    disabled = showLibrary,
                    onClick = { backgroundPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                )
                // Clear — only offered once a wall photo is set, so there is something to remove.
                if (editorUiState.backgroundBitmap != null) {
                    azRailSubItem(
                        id = "wall.clear",
                        hostId = railHostOf("wall.clear"),
                        help = HelpTopic.WALL_CLEAR,
                        text = navStrings.wallClear,
                        disabled = showLibrary,
                        onClick = { editorViewModel.clearBackgroundImage() },
                    )
                }
                azRailSubItem(
                    id = "mode.mockup.lock",
                    hostId = railHostOf("mode.mockup.lock"),
                    help = HelpTopic.IMAGE_LOCK,
                    text = strings.editor.lock,
                    disabled = showLibrary,
                    onClick = { editorViewModel.onToggleModeTransformLocked(EditorMode.MOCKUP) },
                )
            }

            // Trace keeps one mode entry. Its existing Freeze action is the lock icon in the
            // bottom chrome, matching the other modes without adding a second Tools entry.
            azRailHostItem(
                id = "mode.trace",
                help = HelpTopic.TRACE,
                text = navStrings.trace,
                route = EditorMode.TRACE.name,
                disabled = showLibrary,
            )

            

            azRailHostItem(
                id = "host.project",
                help = HelpTopic.MORE,
                text = navStrings.project,
                disabled = showLibrary,
            )
            azRailSubItem(
                id = "proj.new",
                hostId = railHostOf("proj.new"),
                help = HelpTopic.PROJECT_NEW,
                text = navStrings.new,
                disabled = showLibrary,
                onClick = { dashboardViewModel.onNewProjectTriggered() },
            )
            azRailSubItem(
                id = "proj.save",
                hostId = railHostOf("proj.save"),
                help = HelpTopic.PROJECT_SAVE,
                text = navStrings.save,
                disabled = showLibrary,
                onClick = { showSettings = false; showSaveDialog = true },
            )
            // Export is left out where it cannot work: AR without a mode-preview export (standalone, or
            // the backend still resolving) or without the camera, which leaves no frame to read back.
            val exportUnavailable = editorUiState.editorMode == EditorMode.AR &&
                (!arRailPolicy.modePreviewExportAvailable || !hasCameraPermission)
            azRailSubItem(
                id = "proj.export",
                hostId = railHostOf("proj.export"),
                help = HelpTopic.EXPORT,
                text = navStrings.export,
                disabled = showLibrary || exportUnavailable,
                // Mode-dispatched by the caller, which has the CameraX controller (Overlay stills)
                // and a coroutine scope (AR and Overlay capture asynchronously).
                onClick = onExportRequested,
            )
            // Share project: the whole editable project (.gxr), which Library ▸ Import reads back.
            // The one way a project leaves the phone; Export below saves only a flat picture.
            azRailSubItem(
                id = "proj.share",
                hostId = railHostOf("proj.share"),
                help = HelpTopic.SHARE,
                text = navStrings.share,
                disabled = showLibrary || editorUiState.projectId == null,
                onClick = { editorViewModel.shareProject() },
            )
            azRailSubItem(
                id = "proj.load",
                hostId = railHostOf("proj.load"),
                help = HelpTopic.PROJECTS,
                text = navStrings.load,
                disabled = showLibrary,
                onClick = onLoadRequested,
            )
            // Settings: its own entry, last, so it sits at the bottom of the menu (nearest the trigger).
            azRailHostItem(
                id = "settings",
                help = HelpTopic.SETTINGS,
                text = navStrings.settings,
                disabled = showLibrary,
                onClick = { showSettings = true },
            )


            // Help — opens AzNavRail's built-in help overlay (populated by azAdvanced(helpList=...)).
            // Registering it as azHelpRailItem is what makes the overlay reachable: the library toggles
            // the overlay only from a help item, and suppresses its own auto-injected drawer entry when
            // an explicit one exists.
            

            

            // ── Post-hoc decorators ────────────────────────────────────────────
            // State-driven highlights live here instead of inline on each item.
            // azHighlight overrides the item's registered color; items whose
            // condition is false keep their registration colour (navItemColor).

            if (isDesignMode) azHighlight("item.open")
            if (editorUiState.editorMode == EditorMode.AR) {
                if (isWaitingForTap) azHighlight("doodle.create")
                if (arUiState.isFlashlightOn) azHighlight("mode.ar.light")
                if (sunlight) azHighlight("mode.ar.sun")
                if (arUiState.outline.active) azHighlight("mode.ar.outline")
                if (timelapseRecording) azHighlight("mode.ar.timelapse")
                if (arUiState.coopRole == CoopRole.HOST) azHighlight("coop.host")
                if (arUiState.coopRole == CoopRole.GUEST) azHighlight("coop.join")
            }
            if (editorUiState.editorMode == EditorMode.OVERLAY) {
                if (arUiState.isFlashlightOn) azHighlight("mode.overlay.light")
                if (editorUiState.modeAdjustments[EditorMode.OVERLAY]?.isTransformLocked == true)
                    azHighlight("mode.overlay.lock")
                if (isOverlayGyroActive && hasCameraPermission) azHighlight("mode.overlay.gyro")
                if (timelapseRecording) azHighlight("mode.overlay.timelapse")
            }
            if (editorUiState.editorMode == EditorMode.MOCKUP) {
                if (editorUiState.modeAdjustments[EditorMode.MOCKUP]?.isTransformLocked == true)
                    azHighlight("mode.mockup.lock")
            }
            if (editorUiState.editorMode == EditorMode.AR) {
                if (isTouchLocked) azHighlight("mode.ar.freeze")
            }
            if (editorUiState.activePanel == EditorPanel.ADJUST) azHighlight("design.adjust")
            if (editorUiState.activePanel == EditorPanel.COLOR) azHighlight("design.balance")
            if (editorUiState.design?.isInverted == true) azHighlight("design.invert")
            if (editorUiState.design?.isSketch == true) azHighlight("design.outline")
            if (editorUiState.design?.isSubjectIsolated == true) azHighlight("design.isolate")
            if (editorUiState.design?.isStencil == true) azHighlight("design.stencil")
            if (editorUiState.design?.isImageLocked == true) azHighlight("design.lock")

            // State badges: surface important conditions as rail-item alerts.
            if (arUiState.guestEditWasDropped) azItemState("coop", alert = true)
            if (arUiState.trackingFailed) azItemState("mode.ar", alert = true)
    }
}


@Composable
private fun ArCoreUnavailableOverlay(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    compose.conveyance.foundation.ConveyCard(
        // An explicit fill, because convey fills a card in the accent whenever the style's tone is one.
        color = com.hereliesaz.graffitixr.design.theme.BrandColors.Raised,
        modifier = modifier.padding(24.dp).gxrOutline(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(DesignR.string.arcore_required_title),
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(DesignR.string.arcore_required_text),
                color = Color.LightGray,
                textAlign = TextAlign.Center
            )
            ConveyActionButton(
                help = HelpTopic.STORE,
                text = stringResource(DesignR.string.install_arcore),
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW,
                                "market://details?id=com.google.ar.core".toUri())
                        )
                    } catch (_: ActivityNotFoundException) {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW,
                                "https://play.google.com/store/apps/details?id=com.google.ar.core".toUri())
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun CameraPermissionDeniedBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .background(com.hereliesaz.graffitixr.design.theme.DialogSurface, com.hereliesaz.graffitixr.design.theme.HudPillShape)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(DesignR.string.camera_permission_required),
                color = Color.White,
                textAlign = TextAlign.Center
            )
            ConveyActionButton(
                help = HelpTopic.PHONE_SETTINGS,
                text = stringResource(DesignR.string.open_settings),
                onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    context.startActivity(intent)
                },
                selectedColor = com.hereliesaz.graffitixr.design.theme.Danger,
                selectedContentColor = Color.White,
            )
        }
    }
}

/** Starts the app over in a fresh process. */
private fun android.content.Context.restartApp() {
    val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
    startActivity(android.content.Intent.makeRestartActivityTask(launch.component))
    Runtime.getRuntime().exit(0)
}

@Composable
private fun ConveyActionButton(
    text: String,
    onClick: () -> Unit,
    help: HelpTopic,
    modifier: Modifier = Modifier,
    selected: Boolean = true,
    selectedColor: Color = com.hereliesaz.graffitixr.design.convey.GxrConvey.chipColors.selected,
    selectedContentColor: Color = com.hereliesaz.graffitixr.design.convey.GxrConvey.chipColors.onSelected,
) {
    val colors = com.hereliesaz.graffitixr.design.convey.GxrConvey.chipColors
    // The colours differ per caller, so it is built here rather than through GxrChip.
    compose.conveyance.foundation.ConveyChip(
        modifier = modifier.helped(help),
        outline = androidx.compose.foundation.BorderStroke(
            com.hereliesaz.graffitixr.design.convey.GxrConvey.OutlineWidth,
            com.hereliesaz.graffitixr.design.theme.BrandColors.Accent,
        ),
        selected = selected,
        onClick = onClick,
        selectedColor = selectedColor,
        selectedContentColor = selectedContentColor,
        unselectedColor = colors.unselected,
        unselectedContentColor = colors.onUnselected,
        role = androidx.compose.ui.semantics.Role.Button,
        label = {
            Text(
                text = text,
                color = if (selected) selectedContentColor else colors.onUnselected,
            )
        },
    )
}

@Composable
private fun DiagPopup(
    diagLog: String?,
    modifier: Modifier = Modifier,
    strings: AppStrings
) {
    val context = LocalContext.current
    val displayMetrics = context.resources.displayMetrics
    val screenWidthPx = displayMetrics.widthPixels.toFloat()
    val screenHeightPx = displayMetrics.heightPixels.toFloat()

    var offsetX by remember { mutableFloatStateOf(16f) }
    var offsetY by remember { mutableFloatStateOf(80f) }
    var visible by remember { mutableStateOf(true) }
    var copied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (!visible) return

    Box(
        modifier = modifier
            .offset { IntOffset(offsetX.toInt(), offsetY.toInt()) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    offsetX = (offsetX + dragAmount.x).coerceIn(0f, screenWidthPx - 200f)
                    offsetY = (offsetY + dragAmount.y).coerceIn(0f, screenHeightPx - 200f)
                }
            }
            .helped(HelpTopic.DEVELOPER)
            .pointerInput(diagLog) {
                detectTapGestures {
                    val text = diagLog ?: return@detectTapGestures
                    val cm = context.getSystemService(AndroidClipboardManager::class.java)
                    cm.setPrimaryClip(ClipData.newPlainText("diag", text))
                    copied = true
                    scope.launch {
                        kotlinx.coroutines.delay(1500)
                        copied = false
                    }
                }
            }
            .background(
                if (copied) com.hereliesaz.graffitixr.design.theme.StatusWarn.copy(alpha = 0.3f) else com.hereliesaz.graffitixr.design.theme.HudScrim,
                RoundedCornerShape(8.dp)
            )
            .border(
                1.dp,
                if (copied) Color.Green else Color.Cyan,
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .widthIn(max = 300.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (copied) strings.ar.diagCopied else strings.ar.diagTitle,
                    color = if (copied) Color.Green else Color.Cyan,

                    fontFamily = FontFamily.Monospace
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Explicit COPY button in its own gesture region. Tapping the panel body competes
                    // with the drag handler and often loses, so this guarantees a reliable copy target.
                    Text(
                        "COPY",
                        color = if (copied) Color.Green else Color.Cyan,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.helped(HelpTopic.DEVELOPER).pointerInput(diagLog) {
                            detectTapGestures {
                                val text = diagLog ?: return@detectTapGestures
                                val cm = context.getSystemService(AndroidClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("diag", text))
                                copied = true
                                scope.launch {
                                    kotlinx.coroutines.delay(1500)
                                    copied = false
                                }
                            }
                        }
                    )
                    Text(
                        "✕",
                        color = Color.Gray,
                        modifier = Modifier
                            .padding(start = 16.dp)
                            .pointerInput(Unit) {
                                detectTapGestures { _ -> visible = false }
                            }
                    )
                }
            }
            Text(
                text = diagLog ?: strings.ar.diagWaiting,
                color = Color.White,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun CoopNotFoundDialog(
    onDismiss: () -> Unit,
    onHost: () -> Unit,
    onSearch: () -> Unit,
    canHost: Boolean,
    strings: AppStrings
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .helped(HelpTopic.CLOSE)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null
            ) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .background(com.hereliesaz.graffitixr.design.theme.DialogSurface, com.hereliesaz.graffitixr.design.theme.HudPillShape)
                .border(2.dp, Color.Cyan, RoundedCornerShape(16.dp))
                .padding(24.dp)
                .clickable(enabled = false) { }
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coop_none_title),
                    color = Color.Cyan,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coop_none_text),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ConveyActionButton(
                        help = HelpTopic.COOP_HOST,
                        text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coop_host),
                        onClick = { if (canHost) onHost() },
                        selected = canHost,
                        modifier = Modifier.weight(1f)
                    )
                    ConveyActionButton(
                        help = HelpTopic.SEARCH,
                        text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coop_search),
                        onClick = onSearch,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (!canHost) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coop_need_doodle),
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticOverlay(
    uiState: ArUiState,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .border(1.dp, Cyan.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(12.dp)
            .width(220.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(DesignR.string.diag_title),
                color = Cyan,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )

            // "SW STEREO" is gone with the temporal-stereo path it described: that path ran a full
            // block match every frame and handed the disparity to a native no-op, while reporting a
            // depth capability the device did not have.
            val lensMode = if (uiState.isHardwareStereoActive) "MANDATORY HW" else "SINGLE (HW NOT FOUND)"
            DiagnosticRow("Lens Mode", lensMode, if (uiState.isHardwareStereoActive) Cyan else Color.Gray)
            DiagnosticRow("Depth (Ctr)", if (uiState.currentCenterDepth > 0) "%.2fm".format(uiState.currentCenterDepth) else "---", Color.White)

            Spacer(Modifier.height(4.dp))

            Text(text = stringResource(DesignR.string.diag_confidence), color = Color.Gray, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            // "Visible"/"Global" splat confidence removed: getConfidenceAvgs() assigns 0.0 to both
            // unconditionally ("voxel/splat map deleted"), so both bars rendered empty forever. A
            // progress bar pinned at zero reads as "the system is failing", not "this number no
            // longer exists" — the same misreading the debugView `voxels=0` field invited.

            Spacer(Modifier.height(4.dp))

            // "Splats" named the voxel/splat map, which was deleted; this number is now the
            // accumulated ARCore point cloud. A label that names a subsystem the app no longer has
            // sends the reader looking for the wrong thing — the same reason the debugView line
            // stopped printing `voxels=`.
            DiagnosticRow("Map points", "${uiState.splatCount}", Color.White)

            val sensors = uiState.sensorData
            if (sensors != null) {
                Spacer(Modifier.height(4.dp))
                Text(text = stringResource(DesignR.string.diag_sensors), color = Color.Gray, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = "A: %.1f° P: %.1f° R: %.1f°".format(sensors.azimuth, sensors.pitch, sensors.roll),
                    color = Color.White,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

// Eval overlay only renders in debug builds; production users never see it.
private val EVAL_OVERLAY_ENABLED = com.hereliesaz.graffitixr.BuildConfig.DEBUG

/**
 * Live-frame feature count below which a match shortfall is blamed on the capture (dark, blurred,
 * blank wall) rather than on aim. The detector is configured for 1500, and a doodle needs 20 to
 * exist at all, so a frame yielding under 100 is starved regardless of where it's pointed.
 */
private const val FEW_FEATURES_IN_FRAME = 100

/**
 * Live relocalization state: whether the wall doodle exists, whether PnP is locking, and if not,
 * which gate the last attempt missed and by how much.
 *
 * This is deliberately shipped in release (behind the Diagnostic Overlay setting) because the failure
 * modes are all silent otherwise — a relocalizer that has never locked once looks exactly like one
 * that is idle, and the counters that did exist only updated on success.
 */
@Composable
private fun RelocDiagnosticsOverlay(
    diagnostics: RelocDiagnostics,
    corroboration: com.hereliesaz.graffitixr.common.model.CorroborationDiagnostics,
    fusion: com.hereliesaz.graffitixr.common.model.FusionDiagnostics,
    doodlePoints: Int,
    paintingProgress: Float,
    featureProgress: Float = -1f,
    sphereSlamStatus: com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeStatus,
    hybridKpm: com.hereliesaz.graffitixr.common.model.HybridKpmDiagnostics =
        com.hereliesaz.graffitixr.common.model.HybridKpmDiagnostics(),
    onShareReport: () -> Unit,
    captureCount: Int,
    // The two experiment switches, moved here from the debug-only eval panel.
    //
    // Both ship OFF and both stay off until switched on. Off-by-default is right because neither has
    // been validated on a device — no E-series experiment has run — but "unvalidated" argues for a
    // default, not for making them unreachable. Fusion is the correction that stops the overlay
    // drifting, and self-grow is what keeps relocalization alive as the artist paints over the very
    // marks it relocalizes against; a release build that can never enable either has no answer to
    // the two problems the artist actually has.
    fusionEnabled: Boolean,
    onToggleFusion: (Boolean) -> Unit,
    selfGrowEnabled: Boolean,
    onToggleSelfGrow: (Boolean) -> Unit,
    featureMapEnabled: Boolean,
    onToggleFeatureMap: (Boolean) -> Unit,
    autoFocusEnabled: Boolean,
    onToggleAutoFocus: (Boolean) -> Unit,
) {
    val d = diagnostics
    // What to DO about it, not just what happened.
    val (label, hint) = when (d.reject) {
        RelocReject.OK -> "LOCKED" to "matching the surface"
        RelocReject.NO_DOODLE ->
            "NO DOODLE" to "create a Doodle — nothing to match against"
        RelocReject.DISABLED -> "OFF" to "relocalization disabled"
        RelocReject.NO_FEATURES ->
            "NO FEATURES" to "frame has no texture — light, focus or blur"
        RelocReject.FEW_MATCHES ->
            // Same shortfall, opposite causes. Few features in frame at all is a capture problem;
            // plenty of features that don't match is an aiming problem.
            "${d.matches}/8 MATCHES" to if (d.detected < FEW_FEATURES_IN_FRAME) {
                "only ${d.detected} features in frame — more light, or a more detailed patch"
            } else {
                "${d.detected} features but few match — aim at the Doodle, closer and squarer"
            }
        RelocReject.PNP_FAILED ->
            "NO POSE" to "${d.matches} matches, none geometrically consistent"
        RelocReject.FEW_INLIERS ->
            "${d.inliers}/6 INLIERS" to "close — hold steadier, or get square to the surface"
        RelocReject.TYPE_MISMATCH ->
            "TYPE MISMATCH" to "the Doodle needs the SuperPoint model, which isn't available — re-capture the Doodle"
        RelocReject.WALL_INCONSISTENT ->
            "OFF THE WALL" to "a pose was found that does not fit the outline — check the outlined edges"
        RelocReject.UNKNOWN -> "—" to "waiting for the first attempt"
    }
    val locked = d.reject == RelocReject.OK
    androidx.compose.foundation.layout.Column(
        androidx.compose.ui.Modifier
            .background(com.hereliesaz.graffitixr.design.theme.HudScrim)
            .padding(8.dp)
    ) {
        val sphereSignal = when (sphereSlamStatus.mode) {
            com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.ARCORE_SIDECAR ->
                "active=${sphereSlamStatus.active} ref=${sphereSlamStatus.referenceReady} " +
                    "observations=${sphereSlamStatus.trackingData}"
            com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.STANDALONE ->
                "active=${sphereSlamStatus.active} ref=${sphereSlamStatus.referenceReady} " +
                    "mapping=${sphereSlamStatus.mappingData} tracking=${sphereSlamStatus.trackingData}"
            com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.UNRESOLVED ->
                "waiting for backend/capability resolution"
            com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.UNAVAILABLE ->
                "native runtime unavailable"
        }
        DiagnosticRow(
            "SphereSLAM",
            sphereSlamStatus.mode.name,
            if (sphereSlamStatus.active) {
                androidx.compose.ui.graphics.Color.Green
            } else {
                androidx.compose.ui.graphics.Color.Yellow
            },
        )
        DiagnosticRow("", sphereSignal, androidx.compose.ui.graphics.Color.LightGray)
        // The sidecar's verdict on its latest observation, with the numbers it decided on. Only in
        // sidecar mode and only once an observation has been evaluated; the outcome name is the
        // diagnosis (e.g. CORRECTION_TOO_LARGE vs NO_POSE_PAIR call for different fixes).
        if (
            sphereSlamStatus.mode ==
            com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.ARCORE_SIDECAR &&
            hybridKpm.outcome != com.hereliesaz.graffitixr.common.model.HybridKpmOutcome.NOT_SAMPLED
        ) {
            DiagnosticRow(
                "KPM",
                hybridKpm.summary(),
                when (hybridKpm.outcome) {
                    com.hereliesaz.graffitixr.common.model.HybridKpmOutcome.ACCEPTED ->
                        androidx.compose.ui.graphics.Color.Green
                    com.hereliesaz.graffitixr.common.model.HybridKpmOutcome.AWAITING_AGREEMENT ->
                        com.hereliesaz.graffitixr.design.theme.StatusWarn
                    else -> androidx.compose.ui.graphics.Color.Yellow
                },
            )
        }
        DiagnosticRow(
            "Reloc", label,
            if (locked) androidx.compose.ui.graphics.Color.Green else androidx.compose.ui.graphics.Color.Yellow,
        )
        if (hint.isNotEmpty()) {
            DiagnosticRow("", hint, androidx.compose.ui.graphics.Color.LightGray)
        }
        // The ratio is what PoseFusion actually gates on (>= 0.5 to correct at all, >= 0.7 with 20+
        // inliers to hard-snap), so show it rather than making the artist divide two numbers.
        DiagnosticRow(
            "Inliers", "${d.inliers}/${d.matches} (${(d.inlierRatio * 100).toInt()}%)",
            androidx.compose.ui.graphics.Color.White,
        )
        // "0 features" is a MEASUREMENT and must not be printed when nothing was measured.
        //
        // The native relocalizer early-returns on an empty doodle BEFORE it runs the detector,
        // so `detected` keeps its default 0 and the row read "0 FEATURES" on a device — telling an
        // artist their wall had no texture, and sending them to fix the lighting, when the real and
        // only problem was that no target existed to match against. Same for a disabled relocalizer.
        DiagnosticRow(
            "In frame",
            when (d.reject) {
                RelocReject.NO_DOODLE, RelocReject.DISABLED, RelocReject.UNKNOWN ->
                    "not sampled"
                else -> "${d.detected} features"
            },
            androidx.compose.ui.graphics.Color.White,
        )
        // Whether the plane-guided rectification pass is firing. It was dead in practice until the
        // capture view started being stored, so seeing a real angle here is the confirmation that it
        // now runs; "off" means it wasn't eligible (no capture view, not tracking, too few points).
        DiagnosticRow(
            "Oblique",
            if (d.obliquityDeg < 0) "off" else "${d.obliquityDeg}° +${d.rectifiedCorrespondences} corr",
            androidx.compose.ui.graphics.Color.White,
        )
        // The partition, read off the device (IMPLEMENTATION.md 2.11). "FP pts" is the whole
        // doodle; this row is the part reloc is actually allowed to solve against, plus how
        // much of it survived matching and RANSAC. A backbone of 0 with a healthy FP pts is the
        // wall-filling design — the one failure the totals above describe as ordinary bad luck.
        // "—" means the reloc thread has not got far enough to measure it, which is a different
        // state from having measured zero.
        DiagnosticRow(
            "Backbone",
            if (d.backboneFeatures < 0) "—" else buildString {
                append("${d.backboneFeatures} pts")
                if (d.backboneMatches >= 0) append(" · ${d.backboneMatches} corr")
                if (d.backboneInliers >= 0) append(" · ${d.backboneInliers} in")
            },
            if (d.backboneFeatures == 0) {
                androidx.compose.ui.graphics.Color.Red
            } else {
                androidx.compose.ui.graphics.Color.White
            },
        )
        // The persistent wall map and the compass guess: what was tried and what it contributed.
        DiagnosticRow(
            "Wall map",
            if (d.mapVisible < 0) "not used" else
                "${d.mapVisible} tried → ${d.mapCorrespondences} matched" +
                    when (d.sensorPrior) { 2 -> " · compass + outline"; 1 -> " · compass guess"; 0 -> " · pose"; else -> " · whole map" },
            if (d.mapCorrespondences > 0) androidx.compose.ui.graphics.Color.Green else androidx.compose.ui.graphics.Color.LightGray,
        )
        DiagnosticRow("FP pts", doodlePoints.toString(), androidx.compose.ui.graphics.Color.Cyan)

        // Pose fusion: what is actually happening to the overlay, and when nothing is, WHY.
        //
        // Every row above reports a measurement. This one reports a decision, and it is the row to
        // read first when the complaint is "the overlay drifts" — because seven quite different causes
        // produce that same symptom and nothing else on this overlay separates them. A healthy Reloc
        // row above a DISABLED or NO CAPTURE POSE here means the relocalizer is working perfectly and
        // its results are being discarded.
        val fusionState = fusion.state
        DiagnosticRow(
            "Fusion",
            when (fusionState) {
                com.hereliesaz.graffitixr.common.model.FusionState.NOT_SAMPLED -> "—"
                com.hereliesaz.graffitixr.common.model.FusionState.DISABLED -> "OFF"
                com.hereliesaz.graffitixr.common.model.FusionState.NO_ANCHOR -> "no anchor"
                // Spelled out rather than abbreviated: this one sends the artist to "re-create the
                // target", which no other state does, and it is the newest and least familiar.
                com.hereliesaz.graffitixr.common.model.FusionState.NO_CAPTURE_POSE ->
                    "OLD DOODLE — re-create it"
                // Distinct from the line above, which used to cover this case and sent the artist to
                // "re-create" a target that had never been created — directly contradicting the
                // Reloc row's own "NO TARGET" three rows up.
                com.hereliesaz.graffitixr.common.model.FusionState.NO_DOODLE ->
                    "NO DOODLE — create one"
                com.hereliesaz.graffitixr.common.model.FusionState.WAITING_FOR_LOCK -> "waiting for lock"
                com.hereliesaz.graffitixr.common.model.FusionState.COLD_SNAP -> "snapped"
                com.hereliesaz.graffitixr.common.model.FusionState.BLENDING ->
                    "blending a=" + String.format(java.util.Locale.US, "%.2f", fusion.lastAlpha)
                com.hereliesaz.graffitixr.common.model.FusionState.HOLDING -> "holding"
                // A relock reached fusion this tick and was refused (low inlier ratio) while a
                // standing correction already existed — distinct from HOLDING ("nothing arrived").
                com.hereliesaz.graffitixr.common.model.FusionState.RELOCK_REFUSED -> "refusing relock"
                // A large hybrid KPM move is held until repeated observations agree.
                com.hereliesaz.graffitixr.common.model.FusionState.AWAITING_AGREEMENT ->
                    "confirming large move"
            },
            when (fusionState) {
                // Red for the states that mean corrections are being computed and thrown away, or
                // cannot be computed at all. Amber for the transient waits. White for working.
                com.hereliesaz.graffitixr.common.model.FusionState.NO_CAPTURE_POSE,
                com.hereliesaz.graffitixr.common.model.FusionState.NO_DOODLE,
                com.hereliesaz.graffitixr.common.model.FusionState.RELOCK_REFUSED,
                com.hereliesaz.graffitixr.common.model.FusionState.DISABLED ->
                    androidx.compose.ui.graphics.Color.Red
                com.hereliesaz.graffitixr.common.model.FusionState.NO_ANCHOR,
                com.hereliesaz.graffitixr.common.model.FusionState.WAITING_FOR_LOCK,
                com.hereliesaz.graffitixr.common.model.FusionState.AWAITING_AGREEMENT ->
                    com.hereliesaz.graffitixr.design.theme.StatusWarn
                else -> androidx.compose.ui.graphics.Color.White
            },
        )
        // How far the standing correction is pulling the overlay. A few mm is the system working; a
        // few hundred is either a real relock after real drift or a composition error like the one
        // 0.9 fixed — and the two are told apart by whether it STAYS large.
        if (fusion.correctionMm >= 0f) {
            DiagnosticRow(
                "Correction",
                String.format(java.util.Locale.US, "%.0f mm · %.1f°", fusion.correctionMm, fusion.correctionDeg),
                if (fusion.correctionMm > 500f) {
                    com.hereliesaz.graffitixr.design.theme.StatusWarn
                } else {
                    androidx.compose.ui.graphics.Color.White
                },
            )
        }
        // Accepted vs rejected relocks. Rejected ones reached fusion and were refused HERE by
        // MIN_INLIER_RATIO — a different fault from a relocalizer that never locks, and one the
        // Reloc row above cannot show because from its side those attempts succeeded.
        if (fusion.snapsAccepted >= 0) {
            DiagnosticRow(
                "Snaps",
                "${fusion.snapsAccepted} ok · ${fusion.snapsRejected} refused" +
                    if (fusion.lastInlierRatio >= 0f) {
                        String.format(java.util.Locale.US, " · last %.2f", fusion.lastInlierRatio)
                    } else "",
                if (fusion.snapsAccepted == 0 && fusion.snapsRejected > 0) {
                    androidx.compose.ui.graphics.Color.Red
                } else {
                    androidx.compose.ui.graphics.Color.White
                },
            )
        }
        // IMPLEMENTATION.md 4.6 — the corroboration match's own numbers, which are NOT the row
        // below. "Corrob" is instantaneous: of the design features this pose says are in view, how
        // many the wall backs right now, and the radius the gated search used to decide. "Painted"
        // is cumulative over the whole design and moves over hours. They were one number until
        // Phase 4/5b split them, and this row existing separately is what makes the split visible.
        //
        // An empty reading is the gated match never having run, and is a different state from
        // `0/0`, which says the artist is looking away from the design. [corrobGateReason] names
        // WHICH precondition failed — four of them used to render as one indistinguishable dash.
        DiagnosticRow(
            "Corrob",
            if (d.corrobPredicted < 0) corrobGateReason(d.corrobGate) else buildString {
                append("${d.corrobMatched}/${d.corrobPredicted}")
                val r = corroboration.searchRadiusPx
                if (r >= 0f) append(" · r=${r.toInt()}px")
                // The skips are shown only when there are any, because on a healthy frame the
                // number is 0 and a permanent "· 0 skip" trains the eye to ignore the field. When
                // it IS non-zero it is the most important thing in the row: those are predicted
                // features the match declined to test, so the ratio to its left is understated by
                // exactly that much and a low reading may be the radius rather than the wall.
                if (d.corrobLoneSkips > 0) append(" · ${d.corrobLoneSkips} skip")
                // Counts that came from the GLOBAL fallback are a different measurement with a
                // different denominator; saying so is what stops them being read as a Phase-4
                // number.
                append(corrobGateSuffix(d.corrobGate))
            },
            // Amber, not red: zero predicted is the artist looking elsewhere, which is ordinary and
            // self-correcting. Red is reserved for the states that do not fix themselves.
            if (d.corrobPredicted == 0) {
                com.hereliesaz.graffitixr.design.theme.StatusWarn
            } else {
                androidx.compose.ui.graphics.Color.White
            },
        )
        // IMPLEMENTATION.md 3.3 — the promotion gate's geometry term. Shown whenever a lock has
        // measured it, because a low value is the state that silently blocks self-grow: a clustered
        // inlier set produces a confident-looking pose with a badly conditioned rotation, and the
        // gate refusing it is indistinguishable on every other row from self-grow never firing.
        if (corroboration.inlierSpread >= 0f) {
            DiagnosticRow(
                "Spread",
                String.format(java.util.Locale.US, "%.0f%%", corroboration.inlierSpread * 100f),
                // Amber below the promotion threshold: not an error — a clustered lock still
                // relocalizes perfectly well, it just must not be allowed to rewrite the map.
                if (corroboration.inlierSpread <
                    com.hereliesaz.graffitixr.feature.ar.anchor.PromotionGate.MIN_INLIER_SPREAD
                ) {
                    com.hereliesaz.graffitixr.design.theme.StatusWarn
                } else {
                    androidx.compose.ui.graphics.Color.White
                },
            )
        }
        // The residual the search radius' drift term is derived from — and the fastest read on
        // whether a "locked" state is actually a good lock. A green LOCKED with a large reprojection
        // error is a pose that solved and is wrong, which nothing else on this overlay distinguishes.
        if (corroboration.relocReprojPx >= 0f) {
            DiagnosticRow(
                "Reproj",
                String.format(java.util.Locale.US, "%.1f px", corroboration.relocReprojPx),
                androidx.compose.ui.graphics.Color.White,
            )
        }
        // paintingProgress IS a genuine progress signal, not a confidence readout: the cumulative
        // fraction of the design's features the wall has corroborated (MobileGS
        // tryUpdateDoodle). Confidence is the separate mCorroborationConfidence channel,
        // surfaced in the Corrob/Spread/Reproj rows above. A prior pass here
        // mislabeled this "Matched", inheriting RelocStatusBadge's then-mislabeling of the same value
        // (since fixed: the badge's string now reads "painted") — caught by review before merge. "Painted" wasn't wrong about WHAT this is, only imprecise about how
        // literally to take it (it's realized-descriptor coverage, not a physical paint sensor).
        DiagnosticRow("Progress", "${(paintingProgress * 100).toInt()}%", androidx.compose.ui.graphics.Color.White)
        // Area progress above; the feature count (distinctive design features confirmed) is the
        // detail channel that feeds it.
        DiagnosticRow(
            "Detail",
            if (featureProgress < 0f) "—" else "${(featureProgress * 100).toInt()}%",
            androidx.compose.ui.graphics.Color.White,
        )

        // Drift correction. Off means the overlay rides the raw ARCore anchor and will drift as
        // tracking does; on means each accepted relocalization pulls it back. The `Fusion` row above
        // reports what it is actually doing, so the pair reads as control-then-consequence.
        com.hereliesaz.graffitixr.design.components.GxrButton(
            help = HelpTopic.DEVELOPER,
            text = if (fusionEnabled) "Drift correction: ON" else "Drift correction: OFF",
            onClick = { onToggleFusion(!fusionEnabled) },
            kind = if (fusionEnabled) com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary else com.hereliesaz.graffitixr.design.components.GxrButtonKind.Secondary,
        )
        // Self-grow. Promotes newly validated marks into the reloc doodle so relocalization
        // survives the original marks being painted over — the whole point of the teleological
        // doodle, and useless to an artist if it can only be switched on in a debug build.
        //
        // Amber rather than green when on: it is the one switch here that WRITES to the map instead
        // of reading it. A promotion that should not have happened stays in the doodle and
        // compounds, and the remedy is to re-create the target — which replaces the doodle
        // outright (`mWallDescriptors = d.clone()`) rather than merging into it, so the damage is
        // bounded to one target and is undone by an action the app already asks for when the overlay
        // misbehaves. Recoverable, then, but not free, and the colour should say so.
        com.hereliesaz.graffitixr.design.components.GxrButton(
            help = HelpTopic.DEVELOPER,
            text = if (selfGrowEnabled) "Self-grow: ON (writes the map)" else "Self-grow: OFF",
            onClick = { onToggleSelfGrow(!selfGrowEnabled) },
            kind = if (selfGrowEnabled) com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary else com.hereliesaz.graffitixr.design.components.GxrButtonKind.Secondary,
        )

        // The persistent wall feature map (IMPLEMENTATION.md 2b/3): grow it from locked frames and
        // match against it. Amber for the same reason as self-grow — it is the other switch that
        // writes persistent state, and it is what makes the WallFeatureMap in the project record
        // non-empty. Both native flags had no caller at all before this switch existed.
        // The only switch here that changes what ARCore ITSELF sees, rather than what we do with
        // the result — so it is the one to reach for when the whole world is drifting rather than
        // one overlay. AUTO's focal-length sweeps destabilise triangulation on devices with sloppy
        // intrinsics; FIXED's infinity lens is unusable at arm's length in low light. Applied to the
        // live session, so the two can be compared on the same wall without re-entering AR. Cyan,
        // not amber: unlike the two below it writes no persistent state.
        com.hereliesaz.graffitixr.design.components.GxrButton(
            help = HelpTopic.DEVELOPER,
            text = if (autoFocusEnabled) "Focus: AUTO" else "Focus: FIXED (infinity)",
            onClick = { onToggleAutoFocus(!autoFocusEnabled) },
            kind = if (autoFocusEnabled) com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary else com.hereliesaz.graffitixr.design.components.GxrButtonKind.Secondary,
        )

        com.hereliesaz.graffitixr.design.components.GxrButton(
            help = HelpTopic.DEVELOPER,
            text = if (featureMapEnabled) "Feature map: ON (builds + matches)" else "Feature map: OFF",
            onClick = { onToggleFeatureMap(!featureMapEnabled) },
            kind = if (featureMapEnabled) com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary else com.hereliesaz.graffitixr.design.components.GxrButtonKind.Secondary,
        )

        // The whole overlay above answers "what is happening now" for someone holding the phone.
        // This button answers it for someone who is not: it copies an aggregated report of the
        // recent window to the clipboard and opens a share sheet with that report, the eval CSVs and
        // every screenshot taken automatically along the way. Shipped in release beside the rest of
        // the overlay, because the person who can reproduce a field failure is the artist, and until
        // now the only way to get anything back from them was a photograph of a phone screen.
        com.hereliesaz.graffitixr.design.components.GxrButton(
            help = HelpTopic.TARGET_DIAGNOSTICS,
            text = if (captureCount > 0) "Copy + share report ($captureCount shots)" else "Copy + share report",
            onClick = onShareReport,
            kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary,
        )
    }
}

@Composable
private fun EvalOverlay(
    metrics: com.hereliesaz.graffitixr.common.model.EvalLiveMetrics,
    onStartRecord: () -> Unit,
    onStopRecord: () -> Unit,
    onStartLog: () -> Unit,
    onStopLog: () -> Unit,
    onInduceLoss: () -> Unit,
) {
    androidx.compose.foundation.layout.Column(
        androidx.compose.ui.Modifier
            .background(com.hereliesaz.graffitixr.design.theme.HudScrim)
            .padding(8.dp)
    ) {
        DiagnosticRow("Err", if (metrics.errMm >= 0) "%.0fmm / %.1f°".format(metrics.errMm, metrics.errDeg) else "no Doodle", androidx.compose.ui.graphics.Color.Cyan)
        DiagnosticRow("Jitter", "%.1fmm".format(metrics.jitterMm), androidx.compose.ui.graphics.Color.White)
        DiagnosticRow("Avail", "%.0f%%".format(metrics.availability * 100), androidx.compose.ui.graphics.Color.White)
        DiagnosticRow("Recovery", metrics.recoveryMs?.let { "${it}ms" } ?: "—", androidx.compose.ui.graphics.Color.White)
        // Only pnpReloc is timed natively; the other four slots are a permanent -1 sentinel. See
        // StageTimings for why they are not printed.
        DiagnosticRow(
            "Reloc ms",
            com.hereliesaz.graffitixr.feature.ar.eval.StageTimings.formatHud(metrics.stageMs),
            androidx.compose.ui.graphics.Color.Yellow,
        )
        DiagnosticRow("FP pts", metrics.wallCount.toString(), androidx.compose.ui.graphics.Color.Green)
        // NaN is the device not reporting a current: there is no reading to show.
        if (!metrics.batteryMa.isNaN()) {
            DiagnosticRow("Batt", "%.0fmA".format(metrics.batteryMa), androidx.compose.ui.graphics.Color.White)
        }
        androidx.compose.foundation.layout.Row {
            com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.DEVELOPER, text = stringResource(DesignR.string.diag_log_start), onClick = onStartLog)
            com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.DEVELOPER, text = stringResource(DesignR.string.diag_log_stop), onClick = onStopLog)
            com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.DEVELOPER, text = stringResource(DesignR.string.diag_induce_loss), onClick = onInduceLoss)
            com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.DEVELOPER, text = stringResource(DesignR.string.diag_rec_start), onClick = onStartRecord)
            com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.DEVELOPER, text = stringResource(DesignR.string.diag_rec_stop), onClick = onStopRecord)
            // Fusion and self-grow used to live here. They are on RelocDiagnosticsOverlay now,
            // which renders in release behind the same Diagnostic Overlay setting — and which
            // renders in debug too, so this panel loses nothing by not duplicating them. Two
            // buttons for one flag is how the last desync got in.
        }
    }
}

/**
 * The `Corrob` row's value when no gated attempt has run: WHY, rather than a dash.
 *
 * Four preconditions can fail and until now all four rendered identically. They call for entirely
 * different responses, which is the whole reason this is a string and not a bare "—".
 */
private fun corrobGateReason(gate: com.hereliesaz.graffitixr.common.model.CorrobGate): String =
    when (gate) {
        com.hereliesaz.graffitixr.common.model.CorrobGate.NO_ARTWORK -> "no design registered"
        com.hereliesaz.graffitixr.common.model.CorrobGate.NO_PLACEMENT -> "design not placed"
        com.hereliesaz.graffitixr.common.model.CorrobGate.NO_POSE -> "no lock this frame"
        com.hereliesaz.graffitixr.common.model.CorrobGate.BAD_2D -> "BUG: 2D/desc mismatch"
        com.hereliesaz.graffitixr.common.model.CorrobGate.NO_INTRINSICS -> "no intrinsics"
        com.hereliesaz.graffitixr.common.model.CorrobGate.NOT_RUN -> "—"
        com.hereliesaz.graffitixr.common.model.CorrobGate.GATED -> "—"
        com.hereliesaz.graffitixr.common.model.CorrobGate.UNKNOWN -> "unknown code"
    }

/**
 * Appended to a populated `Corrob` row only when the gate says something the counts do not — i.e.
 * the numbers came from the GLOBAL fallback rather than the gated match. That is a different
 * measurement with a different denominator and must not be read as a Phase-4 reading.
 */
private fun corrobGateSuffix(gate: com.hereliesaz.graffitixr.common.model.CorrobGate): String =
    if (gate == com.hereliesaz.graffitixr.common.model.CorrobGate.GATED) "" else " (ungated)"

@Composable
private fun DiagnosticRow(label: String, value: String, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = Color.Gray, fontSize = 11.sp)
        Text(text = value, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Shown when an ARCore anchor exists but the wall doodle does not — the state that used to
 * render as "TARGET ESTABLISHED".
 *
 * This is a real and recoverable failure, not an edge case: back-projection drops any feature whose
 * recovered depth falls outside its 0.1-10 m trust range, so a capture can find well over a thousand
 * features and place none of them on the wall. Without a doodle the reloc thread has nothing to
 * match against, every diagnostic freezes, and the overlay runs on raw VIO and drifts within
 * seconds. Naming it is the difference between "re-capture, squarer and closer" and "this app
 * doesn't work".
 */
@Composable
private fun DoodleIncompleteOverlay(onRecapture: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(com.hereliesaz.graffitixr.design.theme.DialogSurface, com.hereliesaz.graffitixr.design.theme.HudPillShape)
            .border(2.dp, HotPink, com.hereliesaz.graffitixr.design.theme.HudPillShape)
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .widthIn(max = 340.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(DesignR.string.doodle_not_locked_title),
                color = HotPink,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(DesignR.string.doodle_not_locked_text),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            // Not a dead end: the one fix is one tap away.
            com.hereliesaz.graffitixr.design.components.GxrButton(
                help = HelpTopic.RECAPTURE,
                text = stringResource(DesignR.string.doodle_recapture),
                onClick = onRecapture,
                kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary,
            )
        }
    }
}

/**
 * True when the project has something to track against: a wall doodle, a saved surface outline
 * (at least three corners, x/y pairs), or both. Neither is required alone.
 */
internal fun hasTrackingTarget(wallDoodlePoints: Int, surfaceOutline: List<Float>): Boolean =
    wallDoodlePoints > 0 || surfaceOutline.size >= 6

/** The localized name of a pass, by the name the native engine reports; null for one this app does not know. */
internal fun cvPassLabelRes(name: String): Int? = when (name) {
    "features" -> DesignR.string.cv_pass_features
    "colour" -> DesignR.string.cv_pass_colour
    "sketch" -> DesignR.string.cv_pass_sketch
    "mosaic" -> DesignR.string.cv_pass_mosaic
    "posterize2" -> DesignR.string.cv_pass_posterize2
    "posterize4" -> DesignR.string.cv_pass_posterize4
    "cartoon" -> DesignR.string.cv_pass_cartoon
    "blobs" -> DesignR.string.cv_pass_blobs
    "invert" -> DesignR.string.cv_pass_invert
    "warm-luma" -> DesignR.string.cv_pass_warm_luma
    "stencil3" -> DesignR.string.cv_pass_stencil3
    "change" -> DesignR.string.cv_pass_change
    "fill" -> DesignR.string.cv_pass_fill
    "color8" -> DesignR.string.cv_pass_color8
    "saturation" -> DesignR.string.cv_pass_saturation
    "contrast" -> DesignR.string.cv_pass_contrast
    else -> null
}

/** The CV view's legend (see [ArViewModel.toggleCvPreview]): a colour swatch, the pass, found / looking for. */
@Composable
private fun CvPreviewLegend(
    title: String,
    rows: List<com.hereliesaz.graffitixr.common.model.CvPassLegendRow>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text = title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        rows.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(Color(row.argb), CircleShape)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = cvPassLabelRes(row.name)?.let { stringResource(it) } ?: row.name,
                    color = Color.White, fontSize = 11.sp, modifier = Modifier.width(96.dp),
                )
                Text(text = "${row.confirmed}/${row.targets}", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun DistanceBadge(
    distanceMeters: Float,
    imperial: Boolean,
    modifier: Modifier = Modifier
) {
    val feetLabel = stringResource(DesignR.string.unit_feet)
    val cmLabel = stringResource(DesignR.string.unit_centimeters)
    val mLabel = stringResource(DesignR.string.unit_meters)

    val label = formatDistance(distanceMeters, imperial, feetLabel, cmLabel, mLabel)
    Box(
        modifier = modifier
            .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Shared metric/imperial distance label (camera distance badge, Measure result). */
internal fun formatDistance(
    meters: Float,
    imperial: Boolean,
    feetLabel: String,
    cmLabel: String,
    mLabel: String,
): String = if (imperial) {
    "%.1f %s".format(meters * 3.28084f, feetLabel)
} else if (meters < 1f) {
    "${(meters * 100).toInt()} %s".format(cmLabel)
} else {
    "%.1f %s".format(meters, mLabel)
}

/**
 * Surface outline: the screen-centre crosshair, the corners and edges projected onto the wall, a
 * prompt/readout chip (edge lengths, area) and the capture button. The corners are world-locked: the
 * renderer re-projects them every frame, so they follow the wall as the phone moves.
 */
@Composable
private fun OutlinePanel(
    outline: com.hereliesaz.graffitixr.common.model.OutlineUi,
    imperial: Boolean,
    nav: com.hereliesaz.graffitixr.design.theme.NavStrings,
    onShutter: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onRemove: () -> Unit,
    onSave: () -> Unit,
    bottomClearance: androidx.compose.ui.unit.Dp,
) {
    val feet = stringResource(DesignR.string.unit_feet)
    val cm = stringResource(DesignR.string.unit_centimeters)
    val m = stringResource(DesignR.string.unit_meters)
    val count = outline.points.size / 2
    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            fun at(i: Int): androidx.compose.ui.geometry.Offset? {
                val nx = outline.screen.getOrNull(2 * i) ?: return null
                val ny = outline.screen.getOrNull(2 * i + 1) ?: return null
                return if (nx.isNaN() || ny.isNaN()) null
                else androidx.compose.ui.geometry.Offset(nx * size.width, ny * size.height)
            }
            val edges = if (outline.closed) count else count - 1
            for (i in 0 until edges) {
                val a = at(i); val b = at((i + 1) % count)
                if (a != null && b != null) drawLine(Color.White, a, b, strokeWidth = 2.dp.toPx())
            }
            for (i in 0 until count) {
                val c = at(i) ?: continue
                val held = i == outline.grabbed
                drawCircle(Color.Black, radius = 11.dp.toPx(), center = c)
                drawCircle(if (held) Color.Cyan else Color.White, radius = 7.dp.toPx(), center = c)
            }
            // The crosshair: where the next press lands.
            val mid = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
            val arm = 14.dp.toPx()
            drawLine(Color.Black, mid.copy(x = mid.x - arm), mid.copy(x = mid.x + arm), strokeWidth = 4.dp.toPx())
            drawLine(Color.Black, mid.copy(y = mid.y - arm), mid.copy(y = mid.y + arm), strokeWidth = 4.dp.toPx())
            drawLine(Color.White, mid.copy(x = mid.x - arm), mid.copy(x = mid.x + arm), strokeWidth = 2.dp.toPx())
            drawLine(Color.White, mid.copy(y = mid.y - arm), mid.copy(y = mid.y + arm), strokeWidth = 2.dp.toPx())
        }
        // The prompt sits on its button ("Aim at a corner and press" reads into it), both above the chrome.
        androidx.compose.foundation.layout.Column(
          modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomClearance + 12.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                // Consume taps on the chip itself so they don't fall through; its buttons are
                // children and still receive theirs first.
                .pointerInput(Unit) { detectTapGestures { } }
                .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val prompt = when {
                outline.closed && outline.grabbed >= 0 -> nav.outlineHolding
                outline.closed -> nav.outlineClosed
                count == 0 -> nav.outlineAimFirst
                count >= 3 -> nav.outlineCloseHint
                else -> nav.outlineAimNext
            }
            Text(prompt, color = Color.White)
            if (outline.failed) Text(nav.outlineFailed, color = com.hereliesaz.graffitixr.design.theme.StatusWarn)
            if (outline.closed && outline.edgeLengthsM.isNotEmpty()) {
                Text(
                    outline.edgeLengthsM.joinToString(" · ") { formatDistance(it, imperial, feet, cm, m) },
                    color = Color.LightGray,
                )
                val area = if (imperial) outline.areaM2 * 10.7639f else outline.areaM2
                Text(
                    "${nav.outlineArea}: ${"%.2f".format(area)} ${if (imperial) "ft²" else "m²"}",
                    color = Color.LightGray,
                )
            }
            androidx.compose.foundation.layout.Row {
                if (count > 0) com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.CORNER_UNDO, text = nav.outlineUndo, onClick = onUndo, kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Secondary)
                if (count > 0) com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.CORNER_CLEAR, text = nav.outlineClear, onClick = onClear, kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Secondary)
                if (outline.grabbed >= 0) com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.CORNER_REMOVE, text = nav.outlineRemove, onClick = onRemove, kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Secondary)
                if (outline.canSave) com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.EDGES_SAVE, text = nav.outlineSave, onClick = onSave, kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary)
            }
        }
        // The capture button from the doodle capture, reused: the whole press is the shutter.
        com.hereliesaz.graffitixr.feature.ar.ShutterButton(
            help = HelpTopic.CORNER_ADD,
            saved = outline.grabbed >= 0,
            onClick = onShutter,
            label = nav.outlinePlaceCd,
        )
        }
    }
}

/**
 * Status for "this project has a saved ARCore target but it is not matched yet".
 *
 * "Looking for your target..." first; after [DoodleSearchPhase.HINT] a second line with a coarse
 * turn/tilt hint from the compass attitude saved with the target (a sensor prior only; it cannot
 * place the overlay); after [DoodleSearchPhase.OFFER_RECAPTURE] a Recapture button. The
 * TYPE_ROTATION_VECTOR listener is registered only while this composable is shown and updates state
 * at most ~5 Hz, and only when the (5-degree-rounded) hint changes.
 */
@Composable
private fun SavedDoodleSearchStatus(
    savedQuaternion: List<Float>?,
    savedMagneticAccuracy: Int,
    doodleSearchKey: String?,
    canRecapture: Boolean,
    onRecapture: () -> Unit,
    modifier: Modifier = Modifier,
    strings: AppStrings
) {
    val context = LocalContext.current
    var hint by remember(doodleSearchKey) {
        mutableStateOf<DoodleSearchHint>(DoodleSearchHint.Unknown(DoodleSearchHint.Reason.NO_LIVE_ATTITUDE))
    }
    var phase by remember(doodleSearchKey) { mutableStateOf(DoodleSearchPhase.LOOKING) }

    DisposableEffect(context, savedQuaternion, savedMagneticAccuracy) {
        val sm = context.getSystemService(android.content.Context.SENSOR_SERVICE) as? android.hardware.SensorManager
        val sensor = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR)
        var lastMs = 0L
        val listener = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(event: android.hardware.SensorEvent) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastMs < 200L) return
                lastMs = now
                val live = DoodleSearchHintMath.quaternionFromSensorValues(event.values)
                val next = DoodleSearchHintMath.compute(savedQuaternion, savedMagneticAccuracy, live, event.accuracy)
                if (next != hint) hint = next
            }
            override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) {}
        }
        if (sm != null && sensor != null) {
            sm.registerListener(listener, sensor, android.hardware.SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { sm?.unregisterListener(listener) }
    }

    LaunchedEffect(doodleSearchKey) {
        val tracker = DoodleSearchPhaseTracker({ android.os.SystemClock.elapsedRealtime() })
        while (true) {
            phase = tracker.update(searching = true, doodleSearchKey = doodleSearchKey)
            kotlinx.coroutines.delay(500L)
        }
    }

    val hintText: String? = if (phase == DoodleSearchPhase.LOOKING) null else when (val h = hint) {
        is DoodleSearchHint.Unknown -> null
        is DoodleSearchHint.Aligned -> strings.ar.relocFacingIt
        is DoodleSearchHint.Adjust -> listOfNotNull(
            when {
                h.turnDeg > 0 -> strings.ar.relocTurnRight(h.turnDeg)
                h.turnDeg < 0 -> strings.ar.relocTurnLeft(-h.turnDeg)
                else -> null
            },
            when {
                h.tiltDeg > 0 -> strings.ar.relocTiltUp(h.tiltDeg)
                h.tiltDeg < 0 -> strings.ar.relocTiltDown(-h.tiltDeg)
                else -> null
            },
        ).joinToString(" \u00B7 ").ifEmpty { null }
    }

    val infinite = rememberInfiniteTransition(label = "saved_doodle_search")
    val pulse by infinite.animateFloat(
        initialValue = 0.4f, targetValue = 1f, label = "pulse",
        animationSpec = infiniteRepeatable(animation = tween(700, easing = LinearEasing), repeatMode = RepeatMode.Reverse)
    )

    // Grows downward from the pill's top-right corner; the width cap keeps it clear of the
    // top-start distance badge and the centred title row.
    Column(
        modifier = modifier
            .widthIn(max = 220.dp)
            .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).alpha(pulse).background(com.hereliesaz.graffitixr.design.theme.StatusWarn, CircleShape))
            Text(strings.ar.relocLooking, style = MaterialTheme.typography.labelLarge, color = Color.White)
        }
        if (hintText != null) {
            Text(hintText, style = MaterialTheme.typography.bodyMedium, color = Color.White)
        }
        if (phase == DoodleSearchPhase.OFFER_RECAPTURE && canRecapture) {
            // The only way out of a lost track: a full-size (48 dp) button, not a small text link.
            com.hereliesaz.graffitixr.design.components.GxrButton(
                help = HelpTopic.RECAPTURE,
                text = strings.ar.relocRecapture,
                onClick = onRecapture,
                kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary,
            )
        }
    }
}

@Composable
private fun RelocStatusBadge(
    isAnchorEstablished: Boolean,
    paintingProgress: Float,
    locked: Boolean,
    modifier: Modifier = Modifier,
    strings: AppStrings
) {
    val relocState = when {
        !isAnchorEstablished -> RelocState.IDLE
        locked -> RelocState.TRACKING
        else -> RelocState.SEARCHING
    }
    if (relocState == RelocState.IDLE) return

    val infiniteTransition = rememberInfiniteTransition(label = "reloc_pulse")
    // Always call animateFloat (never inside an if/else) and select the value, so the set of
    // composable/remember slots stays stable when relocState flips SEARCHING↔TRACKING — the
    // conditional hook call could otherwise corrupt the slot table.
    val animatedAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f, targetValue = 1f, label = "pulse",
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        )
    )
    val pulseAlpha = if (relocState == RelocState.SEARCHING) animatedAlpha else 1f

    val dotColor = if (relocState == RelocState.TRACKING) com.hereliesaz.graffitixr.design.theme.StatusOk else com.hereliesaz.graffitixr.design.theme.StatusWarn
    val label = when (relocState) {
        RelocState.SEARCHING -> strings.ar.scanning
        RelocState.TRACKING  -> strings.ar.matchedPercent((paintingProgress * 100).toInt())
    }

    Row(
        modifier = modifier
            .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .alpha(pulseAlpha)
                .background(dotColor, CircleShape)
        )
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White)
    }
}

@Composable
private fun AnchorLockFlash(isAnchorEstablished: Boolean, strings: AppStrings) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(isAnchorEstablished) {
        if (isAnchorEstablished) {
            visible = true
            delay(2000L)
            visible = false
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit  = fadeOut(tween(500))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(com.hereliesaz.graffitixr.design.theme.StatusOk.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = com.hereliesaz.graffitixr.design.theme.StatusOk,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.ar.anchorLocked,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}


@Composable
private fun SyncingBadge(
    isSyncing: Boolean,
    modifier: Modifier = Modifier,
    strings: AppStrings
) {
    if (!isSyncing) return

    val infiniteTransition = rememberInfiniteTransition(label = "sync_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f, targetValue = 1f, label = "pulse",
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        )
    )

    Row(
        modifier = modifier
            .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .alpha(pulseAlpha)
                .background(Color.Cyan, CircleShape)
        )
        Text(
            text = strings.ar.syncing,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )
    }
}



/**
 * The picked image's own file name without its extension, or null when the provider gives none: the hint
 * for a new project's name.
 */
private fun imageDisplayName(context: android.content.Context, uri: android.net.Uri): String? {
    val raw = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment
    return raw?.substringAfterLast('/')?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
}

/** Scrolls only when the content does not fit, so that otherwise drags pass through to the picture. */
@Composable
private fun Modifier.scrollWhenFull(): Modifier {
    val state = rememberScrollState()
    return verticalScroll(state, enabled = state.maxValue > 0)
}
