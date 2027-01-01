// FILE: feature/editor/src/main/java/com/hereliesaz/graffitixr/feature/editor/EditorViewModel.kt
package com.hereliesaz.graffitixr.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hereliesaz.graffitixr.common.DispatcherProvider
import com.hereliesaz.graffitixr.common.coop.OpEmitter
import com.hereliesaz.graffitixr.common.util.TouchFollower
import com.hereliesaz.graffitixr.common.util.StepHint
import com.hereliesaz.graffitixr.common.util.LineArt
import com.hereliesaz.graffitixr.common.util.LineHit
import com.hereliesaz.graffitixr.common.model.LineWire
import com.hereliesaz.graffitixr.common.model.linesApply
import com.hereliesaz.graffitixr.common.model.linesDue
import com.hereliesaz.graffitixr.common.model.linesShowing
import com.hereliesaz.graffitixr.common.model.stepWarningDue
import com.hereliesaz.graffitixr.common.model.stepsApply
import com.hereliesaz.graffitixr.common.model.stepLayer
import com.hereliesaz.graffitixr.common.model.StepLink
import com.hereliesaz.graffitixr.common.model.*
import com.hereliesaz.graffitixr.common.util.ImageUtils
import com.hereliesaz.graffitixr.common.util.SketchProcessor
import com.hereliesaz.graffitixr.common.util.StencilProcessor
import com.hereliesaz.graffitixr.common.util.StencilTones
import com.hereliesaz.graffitixr.common.util.computeAutoTune
import com.hereliesaz.graffitixr.common.util.imageStats
import com.hereliesaz.graffitixr.common.util.GallerySaveResult
import com.hereliesaz.graffitixr.common.util.saveBitmapToGallery
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import com.hereliesaz.graffitixr.domain.repository.SettingsRepository
import com.hereliesaz.graffitixr.data.ProjectManager
import com.hereliesaz.graffitixr.feature.editor.export.ExportManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import androidx.core.net.toUri
import kotlin.math.roundToInt

internal fun ModeAdjustment.withoutSpatialPlacement(): ModeAdjustment = copy(
    offsetX = 0f,
    offsetY = 0f,
    scale = 1f,
    rotation = 0f,
    rotationX = 0f,
    rotationY = 0f,
    isTransformLocked = false,
)

internal fun standaloneArAdjustmentForProject(project: GraffitiProject): ModeAdjustment? {
    val saved =
        project.sphereSlamModeAdjustment
            ?: project.modeAdjustments[EditorMode.AR.name]
            ?: return null
    val hasStandaloneFrame = project.sphereSlamReferenceUri != null
    return if (
        hasStandaloneFrame &&
        project.sphereSlamPlacementAnchorGeneration != project.sphereSlamAnchorGeneration
    ) {
        saved.withoutSpatialPlacement()
    } else {
        saved
    }
}

/**
 * Owns the overlay document and its placement.
 *
 * This app's job is getting an image into place for tracing — by lightbox (Trace / Overlay /
 * Mockup) or by projection (AR). Authoring the image belongs to the companion design app, so the
 * painting, stencil and text-authoring pipelines that used to live here have been removed; images
 * arrive already finished, via the picker or an inbound ACTION_SEND share, and leave via
 * [exportImage].
 *
 * What remains is placement (transform, lock) and legibility — opacity, brightness, contrast,
 * saturation, colour balance, invert, plus the two effects that change what the image IS rather
 * than how it is toned: Outline ([onToggleOutline]) and subject isolation
 * ([onToggleSubjectIsolation]). Those two are here rather than in the design app because they serve
 * tracing specifically: an outline is the form you trace, and isolation removes a background that
 * would otherwise be projected onto the wall.
 */
@HiltViewModel
class EditorViewModel @Inject constructor(
    private val projectRepository: ProjectRepository,
    private val settingsRepository: SettingsRepository,
    private val projectManager: ProjectManager,
    private val exportManager: ExportManager,
    @ApplicationContext private val context: Context,
    private val dispatchers: DispatcherProvider,
    private val opEmitter: OpEmitter,
    private val subjectIsolator: SubjectIsolator,
    private val lineArtExtractor: LineArtExtractor,
) : ViewModel(), EditorActions {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState = _uiState.asStateFlow()

    private val history = EditHistory()

    private companion object Placement {
        /** A lock that lasted this long was painted over, not a mistake. */
        const val SETTLED_LOCK_MS = 30_000L
    }
    /** Sequence of peer design ops; a peer bitmap decode applies only if still the newest. */
    private val peerDesignSeq = java.util.concurrent.atomic.AtomicLong(0)
    // Absolute paths of design files this device wrote in the current project: each local import
    // ([applyNewDesign]) and each peer DesignBitmapReplace writes a fresh design_<uuid>.png, so
    // without pruning a project grows by one full-size PNG per replacement. Only files recorded here
    // are ever deleted by [pruneSupersededDesignFiles] (a co-op host's files, referenced through
    // RestoreDesign, never are), and only once the live design, the persisted manifest and the
    // undo/redo history all stop pointing at them. Main thread only.
    private val writtenDesignPaths = mutableSetOf<String>()
    // Design files older than this ViewModel were written by a previous session, so if the saved
    // project does not mention them either, nothing here (undo history starts empty) can need them.
    private val sessionStartMs = System.currentTimeMillis()
    /** [GraffitiProject.snapshotId] of the contents loaded; a different one under the same id reloads. */
    private var loadedSnapshotId: String? = null
    /** Ops this device sent from a shared copy, to tell the host's echo of them from the host's own edits. */
    private val sentOps = ArrayDeque<Op>()
    /** Guest edits held by Freeze: stored already, shown on unlock. Keyed by the project they belong to. */
    private val heldGuestEdits = java.util.concurrent.CopyOnWriteArrayList<HeldGuestEdit>()
    private class HeldGuestEdit(val projectId: String, val op: Op, val standalone: Boolean) {
        /** A newer held edit has replaced it, so it must not be written. */
        @Volatile var superseded = false
    }
    private var projectLoadJob: Job? = null
    private var backgroundLoadJob: Job? = null
    private var importJob: Job? = null
    private val editorSaveMutex = Mutex()

    private fun isCurrentProject(id: String) =
        _uiState.value.projectId == id && projectRepository.currentProject.value?.id == id

    private fun inSharedCopy(): Boolean =
        _uiState.value.projectId?.let { projectManager.isSpectatorProject(it) } == true

    /** A guest's own edit to a shared copy that no host will keep: rejoining must not overwrite it. */
    private fun markSharedCopyEdited(projectId: String) {
        if (!projectManager.isSpectatorProject(projectId)) return
        launchIoCatching { projectManager.markSharedCopyEdited(context, projectId) }
    }

    private fun cancelProjectWork() {
        projectLoadJob?.cancel()
        backgroundLoadJob?.cancel()
        importJob?.cancel()
        designEffectJob?.cancel()
        thumbnailJob?.cancel()
        designSourceBitmap = null
        clearRenderCaches()
    }

    /** Drops every bitmap cached for the current project, so a closed project's pixels can be freed. */
    private fun clearRenderCaches() {
        sheetCache.clear()
        isolatedFor = null
        isolatedResult = null
        sheetMask = null
    }

    // Debounced project-preview thumbnail generation. saveProject() fires on nearly every edit,
    // so the thumbnail is regenerated at most once the edits settle, off the main thread.
    private var thumbnailJob: kotlinx.coroutines.Job? = null


    /**
     * Wall generation the in-memory AR spatial adjustment is currently authored against.
     * Tone lives in the same ModeAdjustment but is frame-independent, so a recapture only resets
     * the spatial fields; the first subsequent AR placement edit binds them to the new generation.
     */
    private var standaloneArPlacementGeneration: Long = 0L
    private var observedStandaloneAnchor: Pair<String, Long>? = null
    private var standaloneArBackendActive: Boolean = false

    /**
     * The design exactly as imported, before Outline or subject isolation.
     *
     * The effects are toggles, so they must be reversible without loss: re-deriving from this each
     * time is what makes turning one off give back the original rather than an image that has been
     * through the pipeline twice. Kept off [EditorUiState] because it is a decode cache, not state
     * the UI reads — the persisted `uri` is the durable copy and this is refilled from it on load.
     */
    private var designSourceBitmap: Bitmap? = null

    /** Cancels a superseded effect recompute, so rapid toggling doesn't pile up full-image work. */
    private var designEffectJob: kotlinx.coroutines.Job? = null

    // Render caches. Declared above the init block, whose project collector clears them.
    private val effectMutex = Mutex()
    private val sheetCache = SheetCache(Runtime.getRuntime().maxMemory() / 4)
    /** Steps: the picture's width on the wall, rounded, so specks are sized for what can be painted. */
    private val stepWallWidth = MutableStateFlow<Float?>(null)
    private val stepRenderer = StepRenderer { sheet, maxDimension ->
        sheetCache[sheet.uri] ?: ImageUtils.loadBitmapAsync(context, sheet.uri.toUri(), maxDimension = maxDimension)
    }

    // Subject isolation of one source bitmap, kept so toggling Isolate or cycling the Stencil view does
    // not repeat the slow segmentation for the same image. Only a success is kept: a failure is tried
    // again next time, and says whether the image or the segmenter was the problem.
    private var isolatedFor: Bitmap? = null
    private var isolatedResult: Bitmap? = null
    private var isolationFailureMessage: String = NO_SUBJECT_MESSAGE

    /** The subject mask of one set of visible sheets; [confidence] is null when they hold no subject. */
    private class SheetMask(
        val source: Bitmap,
        val uris: List<String>,
        val confidence: FloatArray?,
        val width: Int,
        val height: Int,
    )

    private var sheetMask: SheetMask? = null

    /**
     * Outgoing co-op work, run off the main thread one item at a time: emitting an op CBOR-encodes it
     * (and a design's pixels are PNG-encoded first), which is far too slow for the UI thread. One
     * consumer keeps the send order equal to the order the edits were applied.
     */
    private val outgoing = Channel<() -> Unit>(Channel.UNLIMITED)

    private fun emitOp(op: Op) {
        if (inSharedCopy()) {
            sentOps.addLast(op)
            if (sentOps.size > MAX_SENT_OPS) sentOps.removeFirst()
        }
        outgoing.trySend { opEmitter.emit(op) }
    }

    init {
        viewModelScope.launch(dispatchers.default) {
            for (send in outgoing) {
                try {
                    send()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    android.util.Log.e("EditorViewModel", "co-op send failed", e)
                }
            }
        }
        viewModelScope.launch(dispatchers.main) {
            combine(_uiState, steady, ::detailKey).distinctUntilChanged().collectLatest { key ->
                _uiState.update { it.copy(detailBitmap = null, detailOf = null) }
                if (key == null) return@collectLatest
                val full = withContext(dispatchers.io) { renderDetail(key) } ?: return@collectLatest
                _uiState.update { it.copy(detailBitmap = full, detailOf = key.reduced) }
            }
        }
        viewModelScope.launch(dispatchers.main) {
            combine(_uiState, stepWallWidth, ::stepKey).distinctUntilChanged().collectLatest { buildStep(it) }
        }
        viewModelScope.launch(dispatchers.main) {
            combine(_uiState, lineModelRevision, ::lineSourceKey).distinctUntilChanged().collectLatest { buildLines(it) }
        }
        viewModelScope.launch(dispatchers.main) {
            combine(_uiState, lineDrawn, ::lineViewKey).distinctUntilChanged().collectLatest { drawLines(it) }
        }
        viewModelScope.launch(dispatchers.main) {
            settingsRepository.backgroundColor.collect { argb ->
                dispatch(EditorIntent.SetCanvasBackground(Color(argb.toLong() and 0xFFFFFFFFL)))
            }
        }

        // Dominant hand is a device/user-level preference (SettingsRepository), not per-project —
        // an artist doesn't have a different dominant hand per project. Restoring it here on every
        // launch is what makes the Settings toggle survive a restart; without this the reducer's
        // ToggleHandedness only ever flipped an in-memory EditorUiState field that started from the
        // hardcoded default every time the process was recreated. Kept as a live collector (not a
        // one-shot read) so a change made from Settings is reflected immediately if this ViewModel
        // is still alive, matching the backgroundColor collector just above.
        viewModelScope.launch(dispatchers.main) {
            settingsRepository.isRightHanded.collect { isRight ->
                _uiState.update { it.copy(isRightHanded = isRight) }
            }
        }

        // The four perception-debug overlays below this comment used to only dispatch an in-memory
        // reducer intent — indistinguishable in Settings from isRightHanded just above, which
        // genuinely persists, until the process was killed and every one of them silently reverted
        // to its hardcoded default. Restored the same way: a live collector, not a one-shot read.
        viewModelScope.launch(dispatchers.main) {
            settingsRepository.showDiagOverlay.collect { on ->
                _uiState.update { it.copy(showDiagOverlay = on) }
            }
        }
        viewModelScope.launch(dispatchers.main) {
            settingsRepository.showFeaturePoints.collect { on ->
                _uiState.update { it.copy(showFeaturePoints = on) }
            }
        }
        viewModelScope.launch(dispatchers.main) {
            settingsRepository.showPlaneGrids.collect { on ->
                _uiState.update { it.copy(showPlaneGrids = on) }
            }
        }
        viewModelScope.launch(dispatchers.main) {
            settingsRepository.showPoints.collect { on ->
                _uiState.update { it.copy(showPoints = on) }
            }
        }

        viewModelScope.launch(dispatchers.main) {
            projectRepository.currentProject.collect { project ->
                if (project != null) {
                    if (_uiState.value.projectId != project.id) {
                        rememberOpenProject(project.id)
                        loadProject(project)
                    } else if (project.snapshotId != null && project.snapshotId != loadedSnapshotId) {
                        // The same project, rewritten from outside (a rejoined host's snapshot).
                        loadProject(project, replaced = true)
                    } else if (
                        observedStandaloneAnchor !=
                            (project.id to project.sphereSlamAnchorGeneration)
                    ) {
                        onStandaloneAnchorGenerationChanged(project)
                    }
                } else {
                    // Only a project that WAS open and is now closed or deleted is forgotten; the
                    // null a fresh process starts with must not erase what restore is about to read.
                    if (_uiState.value.projectId != null) rememberOpenProject(null)
                    cancelProjectWork()
                    standaloneArPlacementGeneration = 0L
                    observedStandaloneAnchor = null
                    dispatch(EditorIntent.ClearProject)
                    history.clear()
                    updateHistoryCounts()
                    writtenDesignPaths.clear()
                }
            }
        }
    }

    /**
     * Records which project is open so it can be reopened after process death (see
     * [restoreLastOpenProject]). Spectator copies are never recorded: their session does not
     * survive the process. Best-effort; a failed write only costs the restore.
     */
    private fun rememberOpenProject(projectId: String?) {
        if (projectId != null && projectManager.isSpectatorProject(projectId)) return
        launchIoCatching { settingsRepository.setLastOpenProjectId(projectId) }
    }

    /**
     * Reopens the project that was open when the process last died. The navigation back stack is
     * restored by the system but [ProjectRepository.currentProject] lives only in memory, so the
     * editor route can come back with nothing loaded.
     *
     * Returns true when a project is open afterwards (including one that already was), false when
     * there is nothing to restore or it can no longer be loaded, in which case the caller should
     * send the user to the library. Never replaces a project that is already open.
     */
    suspend fun restoreLastOpenProject(): Boolean {
        if (projectRepository.currentProject.value != null) return true
        val id = try {
            settingsRepository.lastOpenProjectId.first()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        } ?: return false
        if (projectManager.isSpectatorProject(id)) return false
        val loaded = try {
            projectRepository.loadProject(id).isSuccess
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            android.util.Log.w("EditorViewModel", "Couldn't restore the last open project", e)
            false
        }
        if (!loaded) launchIoCatching { settingsRepository.setLastOpenProjectId(null) }
        return loaded
    }

    private fun loadProject(project: GraffitiProject, replaced: Boolean = false) {
        cancelProjectWork()
        loadedSnapshotId = project.snapshotId
        sentOps.clear()
        observedStandaloneAnchor = project.id to project.sphereSlamAnchorGeneration
        // This only runs on a genuine project switch (the caller already checked projectId
        // changed) — so anything scoped to the PREVIOUS project must be invalidated here, or it
        // leaks into the new one. Undo history is the sharpest case: left uncleared, pressing
        // Undo in the new project restored and persisted the OLD project's design (it was never
        // cleared anywhere but the null-project path, which a switch never hits). The decoded
        // "before effects" cache is the same class of bug —
        // silently applying stale, previous-project state to the one now on screen.
        history.clear()
        updateHistoryCounts()
        // Files the previous project's peer wrote belong to THAT project's project.json; never
        // judge them against this one's design.
        writtenDesignPaths.clear()
        designSourceBitmap = null

        // Reclaim design images superseded in earlier sessions (the in-memory tracking above only
        // knows this session's writes). Best-effort; the age bound keeps it clear of a new import.
        viewModelScope.launch(dispatchers.io) {
            try {
                projectManager.deleteUnreferencedDesignFiles(context, project.id, sessionStartMs)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.w("EditorViewModel", "Couldn't clean up superseded design files", e)
            }
        }

        // Replaced contents are new pixels even where the file name did not change.
        val current = _uiState.value.design.takeUnless { replaced }
        val loaded = project.design?.toLayer()?.let { design ->
            // This is only reached on a genuine project SWITCH (the caller already filters out
            // reopening the same project id), so `current` here belongs to the project being left,
            // not the one being loaded — this does not skip re-decoding on reopen. The branch only
            // helps in the (rare, and today likely never true, since saved artifacts get a
            // per-project UUID filename) case where the outgoing and incoming projects' designs
            // happen to reference the exact same image uri.
            if (current != null && current.uri == design.uri) design.copy(bitmap = current.bitmap) else design
        }

        dispatch(EditorIntent.LoadedProject(project.id, loaded, project.stepPlan))

        standaloneArPlacementGeneration = project.sphereSlamPlacementAnchorGeneration
        val loadedModeAdjustments = project.modeAdjustments.mapNotNull { (key, value) ->
            val mode = runCatching { EditorMode.valueOf(key) }.getOrNull() ?: return@mapNotNull null
            mode to value
        }.toMap().toMutableMap()
        if (standaloneArBackendActive) {
            loadedModeAdjustments[EditorMode.AR] =
                standaloneArAdjustmentForProject(project) ?: ModeAdjustment()
        }
        dispatch(EditorIntent.SetAllModeAdjustments(loadedModeAdjustments))

        val pendingUri = loaded?.takeIf { it.bitmap == null }?.uri
        if (pendingUri != null) {
            projectLoadJob = viewModelScope.launch(dispatchers.io) {
                // uri is always the untouched import, so this is the effect source; the saved
                // Outline / isolation flags are then re-derived on top of it.
                val source = ImageUtils.loadBitmapAsync(context, pendingUri, maxDimension = MAX_DESIGN_DIMENSION)
                // Project-load restore, not a fresh user toggle -- don't surface the failure toast
                // here even if a stage falls back; recomputeDesignEffects handles the live-toggle
                // case where the user just took an action and needs to see it didn't apply.
                val shown = source?.let { applyDesignEffects(it, loaded).bitmap }
                withContext(dispatchers.main) {
                    if (isCurrentProject(project.id) && _uiState.value.design?.id == loaded.id) {
                        designSourceBitmap = source
                        updateDesign { it.copy(bitmap = shown) }
                        renderSoloSheet()
                    }
                }
            }
        }

        // Wall-doodle restore is ArViewModel's job (loadDoodleIfExists) — it owns the
        // SlamManager singleton and does the partition/legacy-frame/design-placement handling that
        // this class does not replicate. A second loader here used to race it: same currentProject
        // flow, same native engine, undefined order, and this one skipped every one of those steps.

        project.backgroundImageUri?.let { uri ->
            backgroundLoadJob = viewModelScope.launch(dispatchers.io) {
                val bitmap = ImageUtils.loadBitmapAsync(context, uri, maxDimension = MAX_DESIGN_DIMENSION)
                withContext(dispatchers.main) {
                    if (isCurrentProject(project.id)) dispatch(EditorIntent.SetBackgroundBitmap(bitmap))
                }
            }
        }
    }

    private fun onStandaloneAnchorGenerationChanged(project: GraffitiProject) {
        observedStandaloneAnchor = project.id to project.sphereSlamAnchorGeneration
        standaloneArPlacementGeneration = project.sphereSlamPlacementAnchorGeneration
        if (!standaloneArBackendActive) return

        val current = _uiState.value.modeAdjustments[EditorMode.AR]
        if (
            current != null &&
            project.sphereSlamPlacementAnchorGeneration != project.sphereSlamAnchorGeneration
        ) {
            dispatch(EditorIntent.SetModeAdjustment(EditorMode.AR, current.withoutSpatialPlacement()))
        }

        // Only the AR placement entries are invalid: they describe the frame being left.
        clearTransformStash()
        forgetArAdjustmentHistory()
    }

    /**
     * Swap the AR adjustment exposed to the existing gesture/undo UI between backend-specific
     * persistence slots. The controls remain identical; their coordinate state does not.
     */
    fun setStandaloneArBackendActive(active: Boolean) {
        if (standaloneArBackendActive == active) return
        standaloneArBackendActive = active
        val project = projectRepository.currentProject.value ?: return
        standaloneArPlacementGeneration = project.sphereSlamPlacementAnchorGeneration

        val adjustment = if (active) {
            standaloneArAdjustmentForProject(project) ?: ModeAdjustment()
        } else {
            project.modeAdjustments[EditorMode.AR.name] ?: ModeAdjustment()
        }
        dispatch(EditorIntent.SetModeAdjustment(EditorMode.AR, adjustment))
        clearTransformStash()
        forgetArAdjustmentHistory()
    }

    /** Drops the AR placement from undo/redo, keeping every other step (the image, other modes). */
    private fun forgetArAdjustmentHistory() {
        // The frame it was measured in is gone, so it cannot be put back either.
        dispatch(EditorIntent.SetLastLockedPlacement(null))
        arLockedAtMs = null
        rewriteHistory {
            if (it.oldMode == EditorMode.AR) it.copy(oldMode = null, oldModeAdjustment = null) else it
        }
    }

    private fun rewriteHistory(transform: (EditCommand) -> EditCommand) {
        history.rewrite(currentDesignSnapshot(), _uiState.value.modeAdjustments, transform)
        updateHistoryCounts()
    }

    fun setEditorMode(mode: EditorMode) = dispatch(EditorIntent.SetEditorMode(mode))

    // ── Undo / redo ───────────────────────────────────────────────────────────

    private fun pushHistory() {
        history.pushProperty(currentDesignSnapshot(), currentSnapshotMode(), currentModeAdjustmentSnapshot())
        updateHistoryCounts()
    }

    private fun updateHistoryCounts() {
        _uiState.update { it.copy(undoCount = history.undoCount, redoCount = history.redoCount) }
    }

    /** The design, stripped of its bitmap — what we record so an undo can be reverted. */
    private fun currentDesignSnapshot(): Layer? = _uiState.value.design?.copy(bitmap = null)

    /**
     * The mode a snapshot is being taken in — null in DESIGN mode, where there is no whole-design
     * adjustment to capture (design-mode edits go straight to the design layer, already covered by
     * [currentDesignSnapshot]).
     */
    private fun currentSnapshotMode(): EditorMode? =
        _uiState.value.editorMode.takeIf { it != EditorMode.DESIGN }

    /**
     * The active mode's [ModeAdjustment], if the snapshot is being taken outside DESIGN — every
     * gesture and tone control there writes here, not to the design, so it has to travel with the
     * design snapshot for Undo to restore what actually changed.
     */
    private fun currentModeAdjustmentSnapshot(): ModeAdjustment? =
        currentSnapshotMode()?.let { _uiState.value.modeAdjustments[it] ?: ModeAdjustment() }

    override fun onUndoClicked() = stepHistory(history::popUndo)

    override fun onRedoClicked() = stepHistory(history::popRedo)

    /** Pops until a command still does something (see [keepingPinned]), and applies that one. */
    private fun stepHistory(pop: ((EditCommand) -> EditCommand?) -> EditCommand?) {
        while (true) {
            var resolved: EditCommand? = null
            pop { command ->
                resolved = keepingPinned(command)
                resolved?.let { counterCommand(it) }
            } ?: break
            resolved?.let {
                applyHistory(it)
                return
            }
        }
        updateHistoryCounts()
    }

    /**
     * What [command] may restore. The transform lock is not an edit, so history never changes it. While
     * the command's mode is locked the artwork is pinned to the wall: only tone and the like come back,
     * never the placement, and the picture itself is not removed. Null when that leaves nothing to do.
     */
    private fun keepingPinned(command: EditCommand): EditCommand? {
        val mode = command.oldMode ?: return command
        val old = command.oldModeAdjustment ?: return command
        val current = _uiState.value.modeAdjustments[mode] ?: ModeAdjustment()
        if (!current.isTransformLocked) return command.copy(oldModeAdjustment = old.copy(isTransformLocked = false))
        val design = currentDesignSnapshot()
        if (design != null && command.oldDesign == null) return null
        val restored = command.oldDesign?.let { snapshot ->
            if (design == null) snapshot else snapshot.copy(
                scale = design.scale,
                offset = design.offset,
                rotationX = design.rotationX,
                rotationY = design.rotationY,
                rotationZ = design.rotationZ,
            )
        }
        val adjustment = old.copy(
            offsetX = current.offsetX,
            offsetY = current.offsetY,
            scale = current.scale,
            rotation = current.rotation,
            rotationX = current.rotationX,
            rotationY = current.rotationY,
            isTransformLocked = true,
        )
        if (restored == design && adjustment == current) return null
        return command.copy(oldDesign = restored, oldModeAdjustment = adjustment)
    }

    /**
     * The entry that reverses [command]: the current state of the SAME mode [command] touches, not
     * of whichever mode is active now. Snapshotting the active mode meant an undo in one mode
     * followed by a mode switch recorded the wrong mode's adjustment, so redo re-applied that
     * mode's own value and never brought the undone one back.
     */
    private fun counterCommand(command: EditCommand): EditCommand {
        val mode = command.oldMode
        return EditCommand(
            currentDesignSnapshot(),
            mode,
            mode?.let { _uiState.value.modeAdjustments[it] ?: ModeAdjustment() },
        )
    }

    private fun applyHistory(command: EditCommand) {
        // The bitmap is transient and identical across a property-only change, so carry the live one
        // over rather than reloading it from disk.
        val imageChanged = command.oldDesign?.uri != _uiState.value.design?.uri
        val restored = command.oldDesign?.copy(bitmap = if (imageChanged) null else _uiState.value.design?.bitmap)
        val effectsChanged = restored?.isSketch != _uiState.value.design?.isSketch ||
            restored?.isSubjectIsolated != _uiState.value.design?.isSubjectIsolated ||
            restored?.isStencil != _uiState.value.design?.isStencil ||
            restored?.stencilView != _uiState.value.design?.stencilView ||
            restored?.stencilVisibleLayers != _uiState.value.design?.stencilVisibleLayers ||
            restored?.stencilSheets != _uiState.value.design?.stencilSheets
        dispatch(EditorIntent.RestoreDesign(restored))
        // Restore the mode adjustment the snapshot was taken alongside, if any — without this, an
        // outside-DESIGN Undo restored an (unchanged) design and left modeAdjustments exactly where
        // they were, a visible no-op; after a Reset it left the real placement nowhere to come back
        // from once the pre-Reset stash was cleared by RestoreDesign just above.
        if (command.oldMode != null && command.oldModeAdjustment != null) {
            dispatch(EditorIntent.SetModeAdjustment(command.oldMode, command.oldModeAdjustment))
            // Co-op: the restored placement must reach the peer too. emitDesignResync below covers
            // only the design's own props/transform.
            emitOp(Op.ModeTransform(command.oldMode.name, command.oldModeAdjustment))
        }
        saveProject()
        if (restored == null && imageChanged) emitOp(Op.DesignCleared) else emitDesignResync(restored)
        updateHistoryCounts()
        // The carried-over bitmap is only valid while the effect flags are unchanged; undoing an
        // effect toggle has to re-render from the source or the pixels contradict the flags.
        if (imageChanged) {
            // The chosen sheet belonged to the picture being left.
            onSelectStencilSheet(null)
            designEffectJob?.cancel()
            projectLoadJob?.cancel()
            designSourceBitmap = null
            val projectId = _uiState.value.projectId ?: return
            if (restored != null) {
                projectLoadJob = viewModelScope.launch(dispatchers.io) {
                    val source = ImageUtils.loadBitmapAsync(context, restored.uri, maxDimension = MAX_DESIGN_DIMENSION)
                    val shown = source?.let { applyDesignEffects(it, restored).bitmap }
                    withContext(dispatchers.main) {
                        if (isCurrentProject(projectId) && _uiState.value.design?.id == restored.id) {
                            designSourceBitmap = source
                            updateDesign { it.copy(bitmap = shown) }
                            _uiState.value.design?.let { emitOp(Op.DesignReplace(it)) }
                            // Layer.bitmap is @Transient and never serializes, so DesignReplace alone
                            // leaves a guest with metadata pointing at a URI on the HOST's local
                            // filesystem and no pixels. Ship the actual bytes too, the same way
                            // recomputeDesignEffects does for effect toggles.
                            if (shown != null) emitDesignPixels(shown)
                        }
                    }
                }
            }
        } else if (effectsChanged) recomputeDesignEffects()
    }

    // ── The design ────────────────────────────────────────────────────────────

    override fun onAddLayer(uri: Uri) {
        // A design already sitting on the wall is placement work an artist can lose minutes of —
        // replacing it outright with no confirmation is how "Open" ends up eating a mural in
        // progress. Ask first when there is something to lose; a first import has nothing to
        // confirm away.
        if (_uiState.value.design != null) {
            dispatch(EditorIntent.SetPendingReplaceUri(uri))
        } else {
            applyNewDesign(uri)
        }
    }

    override fun confirmReplaceDesign() {
        val uri = _uiState.value.pendingReplaceUri ?: return
        dispatch(EditorIntent.SetPendingReplaceUri(null))
        applyNewDesign(uri)
    }

    override fun cancelReplaceDesign() {
        dispatch(EditorIntent.SetPendingReplaceUri(null))
    }

    private fun applyNewDesign(uri: Uri) {
        val projectId = _uiState.value.projectId ?: return
        importJob?.cancel()
        importJob = viewModelScope.launch(dispatchers.io) {
            try {
            // Cap the imported image at a screen-reasonable size. A full 12MP+ photo is ~48MB as ARGB;
            // decoding/copying/PNG-encoding it (then rendering it as a texture every frame) is what
            // made the first layer take seconds to appear and the canvas lag. 2048px is ample here.
            val bitmap = ImageUtils.loadBitmapAsync(context, uri, maxDimension = MAX_DESIGN_DIMENSION)
            val sourceSide = runCatching {
                ImageUtils.getBitmapDimensions(context, uri).let { maxOf(it.first, it.second) }
            }.getOrDefault(0)
            if (!isCurrentProject(projectId)) return@launch
            if (bitmap != null) {
                val filename = "design_${UUID.randomUUID()}.png"
                val path = projectRepository.saveArtifact(projectId, filename, ImageUtils.bitmapToByteArray(bitmap))
                val localUri = "file://$path".toUri()
                val originalPath = if (sourceSide > MAX_DESIGN_DIMENSION) keepOriginal(projectId, uri) else null

                // Scale 1: the canvas already draws the design ContentScale.Fit inside the screen
                // (MainScreen), and layer.scale multiplies on top of that. A pixel-based fit here
                // shrank the design a second time, so its displayed size depended on its resolution
                // (a 2048px photo landed at ~47% width, an 800px one at 100%).
                val initialScale = 1f

                // Replaces whatever was there: there is exactly one design, and importing is how
                // the artist chooses it.
                val design = Layer(
                    id = UUID.randomUUID().toString(),
                    name = "Design",
                    uri = localUri,
                    bitmap = bitmap,
                    originalUri = originalPath?.let { "file://$it".toUri() },
                    isVisible = true,
                    scale = initialScale
                )

                val adopted = withContext(dispatchers.main) {
                    if (!isCurrentProject(projectId)) return@withContext false
                    pushHistory()
                    // Only now that the new image is in hand is the old one's work abandoned: a failed
                    // import must leave the current design loading and rendering.
                    projectLoadJob?.cancel()
                    designEffectJob?.cancel()
                    // A new import starts with no effects, so it is its own source.
                    designSourceBitmap = bitmap
                    dispatch(EditorIntent.SetDesign(design))
                    emitOp(Op.DesignReplace(design))
                    // Layer.bitmap is @Transient and never serializes, so DesignReplace alone leaves
                    // a guest with metadata pointing at a URI on the HOST's local filesystem and no
                    // pixels — nothing renders until some later, unrelated op happens to also carry
                    // bytes. Ship the pixels too, the same way recomputeDesignEffects does.
                    emitDesignPixels(bitmap)
                    // Tracked so the file this import supersedes is deleted once the saved project
                    // and the undo history have both let go of it (saveProject prunes on success).
                    writtenDesignPaths += path
                    originalPath?.let { writtenDesignPaths += it }
                    saveProject()
                    markSharedCopyEdited(projectId)
                    // Say so rather than let the artist find the lost detail on the wall.
                    if (sourceSide > MAX_DESIGN_DIMENSION) {
                        com.hereliesaz.graffitixr.design.feedback.HudMessages.show(
                            context.getString(
                                if (originalPath != null) com.hereliesaz.graffitixr.design.R.string.msg_image_full_kept
                                else com.hereliesaz.graffitixr.design.R.string.msg_image_reduced,
                                MAX_DESIGN_DIMENSION,
                            ),
                            long = true,
                        )
                    }
                    true
                }
                // The project changed while the image was being written: nothing references the file.
                if (!adopted) {
                    runCatching { File(path).delete() }
                    originalPath?.let { runCatching { File(it).delete() } }
                }
            } else {
                withContext(dispatchers.main) {
                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(context.getString(com.hereliesaz.graffitixr.design.R.string.msg_image_invalid), long = false, error = true)
                }
            }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(dispatchers.main) {
                    if (isCurrentProject(projectId)) _uiState.update { it.copy(effectFailureMessage = "Couldn't import that image.") }
                }
            }
        }
    }

    /**
     * Keeps the imported file at its own resolution beside the working copy, without the camera's
     * metadata. A format whose metadata cannot be cut out is re-encoded, as large as a screen or
     * texture could ever show it. Null when it cannot be kept; the import stands without it.
     */
    private suspend fun keepOriginal(projectId: String, uri: Uri): String? = try {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.readAtMost(MAX_ORIGINAL_BYTES) }
        val cleaned = raw?.let(com.hereliesaz.graffitixr.common.util.ImageMetadata::strip)
        val bytes = cleaned ?: fullResSide(uri)?.let { side ->
            ImageUtils.loadBitmapAsync(context, uri, maxDimension = side)?.let { ImageUtils.bitmapToByteArray(it) }
        }
        bytes?.let { projectRepository.saveArtifact(projectId, "design_${UUID.randomUUID()}_full", it) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("EditorViewModel", "Couldn't keep the original image", e)
        null
    } catch (e: OutOfMemoryError) {
        android.util.Log.w("EditorViewModel", "Not enough memory to keep the original image", e)
        null
    }

    /** The stream's bytes, or null when there are more than [limit]. */
    private fun java.io.InputStream.readAtMost(limit: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (true) {
            val read = read(chunk)
            if (read < 0) return out.toByteArray()
            if (out.size() + read > limit) return null
            out.write(chunk, 0, read)
        }
    }

    // ── Full resolution while the phone is steady ─────────────────────────────

    private val steady = MutableStateFlow(false)

    /** From the motion sensors (and the Link tripod phone): whether the phone is standing still. */
    fun setSteady(isSteady: Boolean) {
        steady.value = isSteady
    }

    /** What the full-resolution picture is made from; null while the reduced copy is the one to show. */
    private data class DetailKey(val reduced: Bitmap, val original: Uri, val isolated: Boolean)

    private fun detailKey(state: EditorUiState, isSteady: Boolean): DetailKey? {
        val design = state.design?.takeIf { isSteady } ?: return null
        val original = design.originalUri ?: return null
        val reduced = design.bitmap ?: return null
        // Outline and stencil are drawn from the reduced copy; drawn larger they would look different.
        if (design.isSketch || design.isStencil || design.stencilSheets.isNotEmpty()) return null
        return DetailKey(reduced, original, design.isSubjectIsolated)
    }

    private suspend fun fullResSide(uri: Uri): Int? {
        val (width, height) = ImageUtils.getBitmapDimensions(context, uri)
        val memory = android.app.ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)
            ?.getMemoryInfo(memory)
        return FullRes.maxSide(
            width, height, MAX_DESIGN_DIMENSION,
            com.hereliesaz.graffitixr.common.util.GpuLimits.maxTextureSize,
            memory.availMem - memory.threshold,
        )
    }

    /** The original, decoded as large as is safe, with [key]'s cut-out; null to stay with the reduced copy. */
    private suspend fun renderDetail(key: DetailKey): Bitmap? = try {
        fullResSide(key.original)?.let { side ->
            ImageUtils.loadBitmapAsync(context, key.original, maxDimension = side)?.let { full ->
                // Mipmapped, so it does not shimmer when drawn smaller than it is.
                (if (key.isolated) cutLike(full, key.reduced) else full).apply { setHasMipMap(true) }
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("EditorViewModel", "Couldn't load the full-resolution image", e)
        null
    } catch (e: OutOfMemoryError) {
        android.util.Log.w("EditorViewModel", "Not enough memory for the full-resolution image", e)
        null
    }

    /** [full] cut to the outline of the isolated [mask], so the subject is the same one, only sharper. */
    private fun cutLike(full: Bitmap, mask: Bitmap): Bitmap {
        val out = full.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawBitmap(
            mask, null, Rect(0, 0, out.width, out.height),
            Paint(Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            },
        )
        return out
    }

    // ── Design effects (Outline, subject isolation) ───────────────────────────

    /**
     * Renders [source] through whichever effects [design] has enabled.
     *
     * Imported stencil sheets are composited first. Isolation runs next and Outline after it, because
     * that is the order the results compose: cut the subject out, then draw the lines of what is left.
     * Reversing it would sketch the background and then throw away the very edges that made it worth
     * sketching.
     *
     * Each stage falls back to its input on failure, so a segmenter that can't find a subject or an
     * OpenCV pass that throws costs the user that one effect, not their image.
     *
     * One render at a time: a superseded job waiting here is cancelled before it starts, and the one
     * running stops at its next stage.
     *
     * @return the resulting bitmap, plus a user-facing message if a REQUESTED stage fell back to
     * its input rather than actually applying (null if every requested stage succeeded, or none
     * were requested).
     */
    private suspend fun applyDesignEffects(source: Bitmap, design: Layer, only: Int? = null): EffectsResult =
        effectMutex.withLock { renderDesignEffects(source, design, only) }

    /** [only] is the imported sheet being viewed alone, or null for every visible sheet. */
    private suspend fun renderDesignEffects(source: Bitmap, design: Layer, only: Int?): EffectsResult {
        var out = source
        var failure: String? = null
        var stencilDark: Boolean? = null
        val sheets = mutableListOf<Pair<StencilSheetSource, Bitmap>>()
        // What subject isolation reads: the visible sheets, so viewing one alone keeps the same cut-out.
        var maskSheets: List<Pair<StencilSheetSource, Bitmap>> = emptyList()
        if (design.stencilSheets.isNotEmpty()) {
            sheetCache.retainOnly(design.stencilSheets.map { it.uri })
            var missing = false
            // No sheet needs more pixels than the composite it is drawn into.
            val maxDimension = maxOf(source.width, source.height).coerceIn(1, MAX_SHEET_DIMENSION)
            val shown = design.stencilSheets.sheetsToShow(only)
            val needed = if (design.isSubjectIsolated) {
                design.stencilSheets.filter { it.visible || it in shown }
            } else shown
            val loaded = mutableListOf<Pair<StencilSheetSource, Bitmap>>()
            for (sheet in needed) {
                currentCoroutineContext().ensureActive()
                // Sheets are decoded once: an adjustment slider re-composites on every move.
                val bitmap = sheetCache[sheet.uri]
                    ?: ImageUtils.loadBitmapAsync(context, sheet.uri.toUri(), maxDimension = maxDimension)?.also {
                        currentCoroutineContext().ensureActive()
                        sheetCache.put(sheet.uri, it)
                    }
                if (bitmap == null) {
                    failure = "A saved stencil sheet could not be loaded."
                    missing = true
                    continue
                }
                loaded += sheet to bitmap
            }
            sheets += loaded.filter { it.first in shown }
            maskSheets = loaded.filter { it.first.visible }.ifEmpty { sheets }
            // With no sheet loadable at all the picture stays; with every sheet hidden it is empty.
            if (sheets.isNotEmpty() || !missing) {
                out = compositeSheets(source, sheets) { sheetPaint(it) }
            }
        }
        currentCoroutineContext().ensureActive()
        if (design.isSubjectIsolated) {
            val isolated = if (sheets.isEmpty()) isolateCached(out) else isolateSheets(source, maskSheets, out)
            if (isolated != null) out = isolated
            else failure = isolationFailureMessage
        }
        currentCoroutineContext().ensureActive()
        if (design.isSketch) {
            // The line network's drawing once its model is there; the dodge-blend effect until then.
            val sketched = lineArtExtractor.sketch(out) ?: SketchProcessor.sketchEffect(out)
            if (sketched != null) out = sketched
            else failure = "Couldn't generate an outline for this image."
        }
        // Outline and Stencil are exclusive (the toggles keep it so); a stored design with both
        // flags set, e.g. from a hand-edited project, gets the outline.
        if (design.isStencil && design.stencilSheets.isEmpty() && !design.isSketch) {
            // The stencil tool always tries to remove the background first. If the design is not
            // already isolated, this tries it here, and if no subject can be found it carries on with
            // the whole image. Only then does the stencil decide whether the image is light or dark
            // and choose its base sheet. Segmentation is the slow part and cycling the view repeats
            // this, so the result for a given source is kept.
            val forStencil = if (design.isSubjectIsolated) out else (isolateCached(out) ?: out)
            currentCoroutineContext().ensureActive()
            val result = StencilProcessor.stencil(forStencil, design.stencilView, design.stencilVisibleLayers)
            if (result != null) {
                out = result.bitmap
                stencilDark = result.dark
            } else failure = "Couldn't make a stencil from this image."
        }
        return EffectsResult(out, failure, stencilDark)
    }

    private fun compositeSheets(
        source: Bitmap,
        sheets: List<Pair<StencilSheetSource, Bitmap>>,
        paint: (StencilSheetSource) -> Paint?,
    ): Bitmap {
        val composite = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composite)
        for ((sheet, bitmap) in sheets) {
            canvas.drawBitmap(bitmap, null, Rect(0, 0, source.width, source.height), paint(sheet))
        }
        return composite
    }

    /** What [applyDesignEffects] produced: the bitmap to show, a failure to report, the stencil's call. */
    private class EffectsResult(val bitmap: Bitmap, val failure: String?, val stencilDark: Boolean?)

    private suspend fun isolateCached(source: Bitmap): Bitmap? {
        if (isolatedFor === source) isolatedResult?.let { return it }
        val result = subjectIsolator.isolate(source)
        currentCoroutineContext().ensureActive()
        val isolated = result.getOrNull()?.isolatedBitmap
        if (isolated != null) {
            isolatedFor = source
            isolatedResult = isolated
        } else {
            noteIsolationFailure(result.exceptionOrNull())
        }
        return isolated
    }

    private fun noteIsolationFailure(cause: Throwable?) {
        isolationFailureMessage = if (cause is SegmenterUnavailableException) {
            "Subject isolation isn't available right now. The image is fine; try again."
        } else {
            NO_SUBJECT_MESSAGE
        }
    }

    /**
     * Isolation of a sheet composite. The composite is a new bitmap on every slider step, so the mask is
     * taken once from the untoned sheets and re-applied to [toned] until another sheet is shown or hidden.
     */
    private suspend fun isolateSheets(
        source: Bitmap,
        sheets: List<Pair<StencilSheetSource, Bitmap>>,
        toned: Bitmap,
    ): Bitmap? {
        val uris = sheets.map { it.first.uri }
        var mask = sheetMask?.takeIf { it.source === source && it.uris == uris }
        if (mask == null) {
            val result = subjectIsolator.isolate(compositeSheets(source, sheets) { null })
            currentCoroutineContext().ensureActive()
            val isolation = result.getOrNull()
            if (isolation == null) {
                noteIsolationFailure(result.exceptionOrNull())
                if (result.exceptionOrNull() is SubjectNotFoundException) {
                    sheetMask = SheetMask(source, uris, null, 0, 0)
                }
                return null
            }
            val confidence = isolation.confidence ?: return isolateCached(toned)
            mask = SheetMask(source, uris, confidence, isolation.isolatedBitmap.width, isolation.isolatedBitmap.height)
            sheetMask = mask
        }
        val confidence = mask.confidence ?: run {
            isolationFailureMessage = NO_SUBJECT_MESSAGE
            return null
        }
        val sized = if (toned.width == mask.width && toned.height == mask.height) toned
        else Bitmap.createScaledBitmap(toned, mask.width, mask.height, true)
        return subjectIsolator.applyConfidenceThreshold(sized, confidence, SubjectIsolator.THRESHOLD)
    }

    /**
     * Re-derives the shown bitmap after an effect toggle, always from [designSourceBitmap] rather
     * than from what is currently displayed — that is what makes the toggles reversible.
     */
    private fun recomputeDesignEffects() {
        val source = designSourceBitmap ?: return
        val projectId = _uiState.value.projectId ?: return
        val design = _uiState.value.design ?: return
        designEffectJob?.cancel()
        designEffectJob = viewModelScope.launch(dispatchers.default) {
            val effects = applyDesignEffects(source, design)
            val rendered = effects.bitmap
            val failureMessage = effects.failure
            withContext(dispatchers.main) {
                if (!isCurrentProject(projectId) || _uiState.value.design?.id != design.id) return@withContext
                updateDesign { it.copy(bitmap = rendered, stencilDark = effects.stencilDark ?: it.stencilDark) }
                if (failureMessage != null) {
                    _uiState.update { it.copy(effectFailureMessage = failureMessage) }
                }
                saveProject()
                // Guests are shown pixels, not a pipeline, so ship the result rather than the flag.
                emitDesignPixels(rendered)
                renderSoloSheet()
            }
        }
    }

    private var soloSheetJob: kotlinx.coroutines.Job? = null

    /** Draws the selected sheet alone into the view-only bitmap. Saves and sends nothing. */
    private fun renderSoloSheet() {
        soloSheetJob?.cancel()
        val only = _uiState.value.selectedStencilSheet ?: return
        val source = designSourceBitmap ?: return
        val design = _uiState.value.design ?: return
        soloSheetJob = viewModelScope.launch(dispatchers.default) {
            val alone = applyDesignEffects(source, design, only).bitmap
            withContext(dispatchers.main) {
                if (_uiState.value.design?.id != design.id || _uiState.value.selectedStencilSheet != only) return@withContext
                _uiState.update { it.copy(soloSheetBitmap = alone) }
            }
        }
    }

    fun onEffectFailureMessageShown() {
        _uiState.update { it.copy(effectFailureMessage = null) }
    }

    /** Outline: turn the image into a sketch that is actually traceable. */
    override fun onToggleOutline() {
        if (_uiState.value.design == null) return
        // recomputeDesignEffects bails out with no-op when designSourceBitmap is null (e.g. a co-op
        // guest that only received design metadata, or a project load whose bitmap decode failed).
        // Checked here, BEFORE pushHistory()/flipping the flag, so that case doesn't consume an undo
        // slot and light up the rail as "on" for an effect that never actually rendered.
        if (designSourceBitmap == null) {
            _uiState.update { it.copy(effectFailureMessage = "Couldn't generate an outline for this image.") }
            return
        }
        pushHistory()
        // Keep persisted stencil sheets available when Outline is switched back off.
        updateDesign { it.copy(isSketch = !it.isSketch) }
        recomputeDesignEffects()
        if (_uiState.value.design?.isSketch == true) offerLineModel()
    }

    // The line-drawing model is downloaded only when the artist says so (see [LineArtExtractor]).
    private var lineModelDeclined = false
    private var lineModelJob: Job? = null

    private fun offerLineModel() {
        if (lineArtExtractor.isModelReady || lineModelDeclined || lineModelJob?.isActive == true) return
        _uiState.update {
            it.copy(lineModel = LineModelState.ASK, lineModelMegabytes = lineArtExtractor.missingMegabytes)
        }
    }

    /** "Not now" holds until the app is started again. */
    fun onLineModelDeclined() {
        lineModelDeclined = true
        _uiState.update { it.copy(lineModel = LineModelState.IDLE) }
    }

    fun onLineModelAccepted() {
        if (lineModelJob?.isActive == true) return
        _uiState.update { it.copy(lineModel = LineModelState.DOWNLOADING) }
        lineModelJob = viewModelScope.launch(dispatchers.main) {
            val result = lineArtExtractor.download()
            _uiState.update { it.copy(lineModel = if (result.isSuccess) LineModelState.IDLE else LineModelState.FAILED) }
            // The picture may have changed, or Lines been switched off, while it was on its way.
            // One model may have arrived without the other: that is one more pass than before.
            lineModelRevision.value++
            if (_uiState.value.design?.isSketch == true) recomputeDesignEffects()
        }
    }

    fun onLineModelFailureShown() {
        _uiState.update { it.copy(lineModel = LineModelState.IDLE) }
    }

    /**
     * The design's line drawing with its strokes, in the picture's pixel coordinates: for anything
     * that goes through it stroke by stroke (show [com.hereliesaz.graffitixr.common.util.LineDrawing.reveal],
     * never the strokes). Null without a design or the model.
     */
    suspend fun designLineDrawing(): com.hereliesaz.graffitixr.common.util.LineDrawing? {
        val design = _uiState.value.design ?: return null
        // A hand phone may hold only the picture itself.
        val source = designSourceBitmap ?: design.bitmap?.takeIf { !design.isSketch && !design.isStencil } ?: return null
        return withContext(dispatchers.default) {
            // The same picture the effect draws from: composited and isolated, not yet outlined.
            lineArtExtractor.drawing(applyDesignEffects(source, design.copy(isSketch = false, isStencil = false)).bitmap)
        }
    }

    /** Subject isolation: drop everything the segmenter does not read as the subject. */
    override fun onToggleSubjectIsolation() {
        if (_uiState.value.design == null) return
        if (designSourceBitmap == null) {
            _uiState.update { it.copy(effectFailureMessage = "Couldn't isolate a subject in this image.") }
            return
        }
        pushHistory()
        updateDesign { it.copy(isSubjectIsolated = !it.isSubjectIsolated) }
        recomputeDesignEffects()
    }

    /** Individual sheets of an existing stencil remain viewable; no stencil is generated here. */
    override fun onToggleStencilSheet(sheet: StencilView) {
        if (sheet == StencilView.ALL) return
        val design = _uiState.value.design ?: return
        if (!design.isStencil || designSourceBitmap == null) return
        val bit = StencilTones.visibleMask(sheet)
        val visible = design.stencilVisibleLayers ?: StencilTones.visibleMask(design.stencilView)
        pushHistory()
        updateDesign { it.copy(stencilVisibleLayers = visible xor bit) }
        recomputeDesignEffects()
    }

    /** Toggle an imported sheet's visibility while retaining every other saved sheet and its order. */
    override fun onToggleImportedStencilSheet(index: Int) {
        val design = _uiState.value.design ?: return
        if (index !in design.stencilSheets.indices || designSourceBitmap == null) return
        pushHistory()
        updateDesign {
            it.copy(stencilSheets = it.stencilSheets.mapIndexed { i, sheet ->
                if (i == index) sheet.copy(visible = !sheet.visible) else sheet
            })
        }
        recomputeDesignEffects()
    }

    // ── Background (Mockup wall photo) ────────────────────────────────────────

    /** The project whose wall photo has already been offered as the Mockup background, so Clear stays cleared. */
    private var wallPhotoOfferedFor: String? = null

    /**
     * Entering Mockup with no background: use the project's wall photo for it, the blank-wall photo first (no marks
     * on it), else the Doodle's capture photo. Only an empty background is ever filled, and only once per project
     * per session, so a background the user chose or cleared is left as it is.
     */
    fun useWallPhotoAsBackgroundIfNone() {
        val project = projectRepository.currentProject.value ?: return
        if (wallPhotoOfferedFor == project.id) return
        wallPhotoOfferedFor = project.id
        if (_uiState.value.backgroundBitmap != null || project.backgroundImageUri != null) return
        val uri = project.cleanWallUri ?: project.arCoreCaptureImageUri ?: return
        setBackgroundImage(uri)
    }

    /** A new blank-wall photo becomes the Mockup background too, but only if there is none yet. */
    fun useAsBackgroundIfNone(uri: Uri) {
        val project = projectRepository.currentProject.value ?: return
        if (_uiState.value.backgroundBitmap != null || project.backgroundImageUri != null) return
        setBackgroundImage(uri)
    }

    fun setBackgroundImage(uri: Uri) {
        val projectId = _uiState.value.projectId ?: return
        backgroundLoadJob?.cancel()
        dispatch(EditorIntent.SetLoading(true))
        backgroundLoadJob = viewModelScope.launch(dispatchers.main) {
            try {
                // Same cap as the design-import path (applyNewDesign) and for the same reason: a
                // full 12MP+ wall photo is ~48MB as ARGB, and decoding/PNG-encoding it at full
                // resolution (then rendering it as a texture every frame) is needless — 2048px is
                // ample for a background photo too.
                val bitmap = withContext(dispatchers.io) {
                    ImageUtils.loadBitmapAsync(context, uri, maxDimension = 2048)
                } ?: error("Couldn't load that image.")
                if (!isCurrentProject(projectId)) return@launch
                withContext(dispatchers.io) {
                    val path = projectRepository.saveArtifact(projectId, "bg_${UUID.randomUUID()}.png", ImageUtils.bitmapToByteArray(bitmap))
                    projectRepository.updateProject {
                        if (it.id == projectId) it.copy(backgroundImageUri = "file://$path".toUri()) else it
                    }
                }
                if (isCurrentProject(projectId)) dispatch(EditorIntent.SetBackgroundBitmap(bitmap))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (isCurrentProject(projectId)) _uiState.update { it.copy(effectFailureMessage = "Couldn't load that image.") }
            } finally {
                if (isCurrentProject(projectId)) dispatch(EditorIntent.SetLoading(false))
            }
        }
    }

    fun clearBackgroundImage() {
        val projectId = _uiState.value.projectId ?: return
        backgroundLoadJob?.cancel()
        backgroundLoadJob = viewModelScope.launch(dispatchers.main) {
            try {
                withContext(dispatchers.io) {
                    projectRepository.updateProject {
                        if (it.id == projectId) it.copy(backgroundImageUri = null) else it
                    }
                }
                if (isCurrentProject(projectId)) dispatch(EditorIntent.SetBackgroundBitmap(null))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (isCurrentProject(projectId)) _uiState.update { it.copy(effectFailureMessage = "Couldn't remove the wall photo.") }
            }
        }
    }

    // ── Persistence ───────────────────────────────────────────────────────────

    fun saveProject(name: String? = null, onComplete: (Boolean) -> Unit = {}) {
        val snapshot = _uiState.value
        val currentProject = projectRepository.currentProject.value
        // These belong to the SAME logical editor snapshot. Reading either later on IO can pair an
        // old spatial transform with a newer wall generation if recapture completes while this save
        // is queued. Snapshot them before launching, exactly like the UI state above.
        val snapshotStandaloneActive = standaloneArBackendActive
        val snapshotPlacementGeneration = standaloneArPlacementGeneration
        val snapshotContents = loadedSnapshotId
        val held = heldGuestEdits.toList()
        // With no host attached, an edit to a shared copy exists only here.
        if (!opEmitter.hasSession()) snapshot.projectId?.let { markSharedCopyEdited(it) }
        viewModelScope.launch(dispatchers.main) {
            try {
                editorSaveMutex.withLock {
                    withContext(dispatchers.io) {
                        val updatedDesign = snapshot.design?.toOverlayLayer()
                        val modeAdjustments = snapshot.modeAdjustments.mapKeys { it.key.name }
                        val placementGeneration = snapshotPlacementGeneration
                        val standaloneActive = snapshotStandaloneActive
                        val standaloneAdjustment = snapshot.modeAdjustments[EditorMode.AR]

                        // The edit belongs to the project the editor had open when it was made,
                        // which is not necessarily the one open by the time this runs.
                        val projectId = snapshot.projectId

                        if (projectId == null) {
                            check(currentProject == null) { "Project is still loading" }
                            projectRepository.createProject(
                                GraffitiProject(
                                    name = name ?: "New Project",
                                    design = updatedDesign,
                                    modeAdjustments = modeAdjustments,
                                    stepPlan = snapshot.stepPlan,
                                )
                            )
                        } else {
                            // Atomic read-modify-write: a concurrent AR wall-feature-map save merges into the SAME
                            // currentProject, so writing a full stale copy here would drop its wall map (and vice
                            // versa). The transform only touches the editor-owned fields.
                            var applied = false
                            val transform: (GraffitiProject) -> GraffitiProject = transform@{ current ->
                                if (current.id != projectId) return@transform current
                                applied = true
                                // Rewritten from outside since this state was read: it must not come back.
                                if (current.snapshotId != null && current.snapshotId != snapshotContents) {
                                    return@transform current
                                }
                                val persistedModeAdjustments =
                                    if (standaloneActive) {
                                        val withoutAr = modeAdjustments - EditorMode.AR.name
                                        val arCore = current.modeAdjustments[EditorMode.AR.name]
                                        if (arCore != null) {
                                            withoutAr + (EditorMode.AR.name to arCore)
                                        } else {
                                            withoutAr
                                        }
                                    } else {
                                        modeAdjustments
                                    }
                                val saved = current.copy(
                                    name = name ?: current.name,
                                    design = updatedDesign,
                                    modeAdjustments = persistedModeAdjustments,
                                    stepPlan = snapshot.stepPlan ?: current.stepPlan,
                                    sphereSlamModeAdjustment =
                                        if (standaloneActive) {
                                            standaloneAdjustment
                                        } else {
                                            current.sphereSlamModeAdjustment
                                        },
                                    sphereSlamPlacementAnchorGeneration =
                                        if (
                                            standaloneActive &&
                                            current.sphereSlamReferenceUri != null
                                        ) {
                                            placementGeneration
                                        } else {
                                            current.sphereSlamPlacementAnchorGeneration
                                        },
                                    lastModified = System.currentTimeMillis(),
                                )
                                // Guest edits still held by Freeze are not on screen yet; keep them.
                                held.filter { it.projectId == projectId }
                                    .fold(saved) { p, edit -> p.withGuestEdit(edit.op, edit.standalone) }
                            }
                            projectRepository.updateProject(transform)
                            // Switched away before this ran: write the project it was made in.
                            if (!applied && projectRepository.currentProject.value?.id != projectId) {
                                projectRepository.updateStoredProject(projectId, transform)
                            }
                        }

                        // Explicit Save persists the editable project; image export is a separate action.

                    }
                }
                scheduleThumbnailUpdate()
                // The manifest now points at the saved design, so earlier design files may be free.
                pruneSupersededDesignFiles()
                onComplete(true)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // Don't let a failed save die silently — the user believes their work is safe.
                android.util.Log.e("EditorViewModel", "Failed to save project", e)
                // The check() above throws IllegalStateException for an in-flight
                // project-switch/lifecycle race, not a storage problem — reporting those as
                // "storage may be full" is misleading. Keep that message for genuine IO failures.
                val message = if (e is IllegalStateException) {
                    "Couldn't save — try again"
                } else {
                    "Couldn't save the project — storage may be full"
                }
                withContext(dispatchers.main) {
                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(message, long = true, error = true)
                    onComplete(false)
                }
            }
        }
    }

    /**
     * Regenerates the project's preview thumbnail off the main thread, debounced so the rapid
     * stream of autosaves doesn't composite on every adjustment.
     */
    private fun scheduleThumbnailUpdate() {
        val projectId = _uiState.value.projectId ?: return
        // Snapshot the design NOW, not after the debounce delay below. This is called again on
        // every edit (each call cancels the previous job and restarts the 2s timer), so a fresh
        // snapshot here already picks up the latest edit — reading _uiState.value.design after the
        // delay instead bought nothing for that case, but did mean that if the user switched
        // projects inside the 2s window, this composited whatever project happened to be current
        // when the delay elapsed into the id captured above, writing one project's live artwork
        // into a DIFFERENT project's thumbnail file.
        val design = _uiState.value.design?.takeIf { it.isVisible && it.bitmap != null } ?: return
        // Confine the job cancel/assign to the main thread so concurrent saveProject() calls (which
        // run on the multi-threaded IO dispatcher) can't race on thumbnailJob and leak coroutines.
        viewModelScope.launch(dispatchers.main) {
            // This launch is queued: by the time it runs, the project may have been switched or
            // deleted, and cancelProjectWork() has already cancelled the thumbnailJob it would
            // replace. Starting a job now would write into (and re-create the folder of) a project
            // that is no longer open.
            if (!isCurrentProject(projectId)) return@launch
            thumbnailJob?.cancel()
            thumbnailJob = viewModelScope.launch(dispatchers.default) {
                try {
                    kotlinx.coroutines.delay(2000)
                    if (!isCurrentProject(projectId)) return@launch
                    // NOTE: this uses the full display size, which includes system bars/insets and so
                    // can differ from the editor Box's actual content region — the composite's Fit math
                    // then frames the design slightly differently from what the artist saw on screen.
                    // For this downscaled thumbnail the difference is cosmetic; pixel-accurate framing
                    // (here and in the default export path) needs the real editor-box size plumbed in,
                    // which must be verified on-device before changing.
                    val metrics = context.resources.displayMetrics
                    val w = metrics.widthPixels.takeIf { it > 0 } ?: 1080
                    val h = metrics.heightPixels.takeIf { it > 0 } ?: 1920
                    val composite = exportManager.composite(design, w, h)
                    // Downscale to a small preview so the file stays tiny and decodes fast.
                    val maxDim = 512
                    val longest = maxOf(composite.width, composite.height).coerceAtLeast(1)
                    val scale = maxDim.toFloat() / longest
                    val thumb = if (scale < 1f) {
                        Bitmap.createScaledBitmap(
                            composite,
                            (composite.width * scale).toInt().coerceAtLeast(1),
                            (composite.height * scale).toInt().coerceAtLeast(1),
                            true
                        )
                    } else composite
                    val bytes = ImageUtils.bitmapToByteArray(thumb)
                    if (thumb !== composite) thumb.recycle()
                    composite.recycle()
                    if (!isCurrentProject(projectId)) return@launch
                    val path = projectRepository.saveArtifact(projectId, "thumbnail.png", bytes)
                    if (!isCurrentProject(projectId) && projectRepository.getProject(projectId) == null) {
                        // The project was deleted in the instant between the check and the write,
                        // and saveArtifact re-created its folder: remove the stray file (and the
                        // folder, which File.delete only removes while empty).
                        File(path).let { it.delete(); it.parentFile?.delete() }
                        return@launch
                    }
                    projectRepository.updateProject {
                        if (it.id == projectId) it.copy(thumbnailUri = "file://$path".toUri()) else it
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // Thumbnails are best-effort; never let one crash the app.
                    android.util.Log.e("EditorViewModel", "Failed to generate thumbnail", e)
                }
            }
        }
    }

    /**
     * Shares an editable `.gxr` archive, including the wall doodle, through ACTION_SEND.
     * ProjectManager and Co-op use the same ZIP format so another painter can reopen the wall.
     *
     * Written to cacheDir (not Downloads/MediaStore) since this copy is a share intermediate, not
     * a thing the user manages — matching MainActivity's `shareDiagnosticBundle`'s existing
     * cache+FileProvider pattern elsewhere in the app. Result reaches the UI via
     * [EditorUiState.shareProjectUri], a
     * one-shot signal cleared by [onShareProjectUriConsumed] once MainActivity has launched the
     * chooser, mirroring this file's other transient-signal fields (see [onLockedFeedbackShown]).
     */
    fun shareProject() {
        if (projectRepository.currentProject.value == null) {
            com.hereliesaz.graffitixr.design.feedback.HudMessages.show(context.getString(com.hereliesaz.graffitixr.design.R.string.msg_nothing_to_share), long = false)
            return
        }
        // exportProjectToUri reads project.json straight off disk, not the editor's in-memory state.
        // Flush that state through the real save path first: saveProject() snapshots the CURRENT
        // editor state, queues behind any save already in flight (editorSaveMutex, then the
        // repository's saveMutex), and reports completion only once it is on disk. (An identity
        // updateProject { it } does not do this — the repository skips a no-op transform outright.)
        // A failed save has already told the user; sharing a stale archive would hide that.
        saveProject { saved -> if (saved) exportAndShareProject() }
    }

    private fun exportAndShareProject() {
        viewModelScope.launch(dispatchers.io) {
            val project = projectRepository.currentProject.value ?: return@launch
            try {
                val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
                // project.name is free-form user text (SaveProjectDialog only rejects blank), so a
                // name like "North/Wall" must not reach the filesystem as a path — File(shareDir,
                // "North/Wall.gxr") resolves into a nonexistent "North/" subdirectory, silently
                // failing the export (exportProjectToUri catches and logs internally, never
                // throwing) and leaving this code to hand the share sheet a URI for a file that was
                // never written. Collapse anything that isn't alphanumeric/dot/dash/underscore.
                val safeName = project.name.map { c ->
                    if (c.isLetterOrDigit() || c == '.' || c == '-' || c == '_') c else '_'
                }.joinToString("").ifBlank { "wall" }
                val file = File(shareDir, "$safeName.gxr")
                // Delete first: a previous export with the same name must never be shared as if it
                // were this one, and a failed write must never be shared as a complete archive.
                file.delete()
                if (!projectManager.exportProjectToUri(context, project.id, Uri.fromFile(file))) {
                    file.delete()
                    throw java.io.IOException("Export failed")
                }
                val contentUri = androidx.core.content.FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file
                )
                withContext(dispatchers.main) {
                    _uiState.update { it.copy(shareProjectUri = contentUri) }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(dispatchers.main) {
                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(context.getString(com.hereliesaz.graffitixr.design.R.string.msg_share_failed), long = true, error = true)
                }
            }
        }
    }

    fun onShareProjectUriConsumed() {
        _uiState.update { it.copy(shareProjectUri = null) }
    }

    // ── Export / interop ──────────────────────────────────────────────────────

    /**
     * Export the current view as a PNG saved to the gallery.
     *
     * @param backgroundBitmap When non-null, used as the export's background (Overlay: the CameraX
     *   still; AR: the composited GL framebuffer readback that already includes the wall-anchored
     *   overlay). When null, per-mode default applies.
     * @param skipLayerComposite When true, the [backgroundBitmap] IS the export — the design is
     *   not drawn on top. Set by the AR path because the GL readback already contains it as the
     *   wall-anchored quad; drawing it again would double-draw.
     */
    fun exportImage(backgroundBitmap: Bitmap? = null, skipLayerComposite: Boolean = false) {
        viewModelScope.launch(dispatchers.default) {
            dispatch(EditorIntent.SetLoading(true))
            try {
                val exportBitmap = if (skipLayerComposite && backgroundBitmap != null) {
                    backgroundBitmap
                } else {
                    val metrics = context.resources.displayMetrics
                    val bgBmp = backgroundBitmap
                        ?: if (_uiState.value.editorMode == EditorMode.MOCKUP) _uiState.value.backgroundBitmap else null
                    // Every gesture and tone control outside DESIGN mode writes to modeAdjustments,
                    // not the layer — omitting it here exported the design at its untouched default
                    // placement regardless of what was on screen in Overlay/Mockup/Trace.
                    val modeAdj = _uiState.value.editorMode
                        .takeIf { it != EditorMode.DESIGN }
                        ?.let { _uiState.value.modeAdjustments[it] }
                    exportManager.composite(
                        _uiState.value.design,
                        metrics.widthPixels.takeIf { it > 0 } ?: 1080,
                        metrics.heightPixels.takeIf { it > 0 } ?: 1920,
                        backgroundBitmap = bgBmp,
                        backgroundColor = android.graphics.Color.TRANSPARENT,
                        modeAdj = modeAdj,
                    )
                }

                val result = saveBitmapToGallery(context, exportBitmap)

                withContext(dispatchers.main) {
                    dispatch(EditorIntent.SetLoading(false))
                    // Only a refused write is a permissions problem (API 26-28 without
                    // WRITE_EXTERNAL_STORAGE); every other failure says it plainly instead of
                    // sending the user to settings that cannot fix it.
                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(when (result) {
                            GallerySaveResult.SAVED -> "Image exported to gallery"
                            GallerySaveResult.PERMISSION_DENIED ->
                                context.getString(DesignR.string.export_failed_permission)
                            GallerySaveResult.FAILED -> context.getString(DesignR.string.export_failed)
                        }, long = true, error = result != GallerySaveResult.SAVED)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(dispatchers.main) {
                    dispatch(EditorIntent.SetLoading(false))
                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(context.getString(com.hereliesaz.graffitixr.design.R.string.msg_export_failed), long = true, error = true)
                }
            }
        }
    }

    // ── Settings / perception layers ──────────────────────────────────────────

    /**
     * Flips the in-memory placement immediately (so the rail docks on the other side without
     * waiting on IO) and persists the new value to [SettingsRepository] so it survives a restart.
     * Previously this only dispatched the reducer intent — a purely in-memory `EditorUiState` flip
     * with no write to DataStore, even though a working persisted `isRightHanded` flow already
     * existed on [SettingsRepository] and just had no caller.
     */
    fun toggleHandedness() {
        dispatch(EditorIntent.ToggleHandedness)
        val isRightHanded = _uiState.value.isRightHanded
        launchIoCatching { settingsRepository.setRightHanded(isRightHanded) }
    }
    fun toggleDiagOverlay() {
        dispatch(EditorIntent.ToggleDiagOverlay)
        val on = _uiState.value.showDiagOverlay
        launchIoCatching { settingsRepository.setShowDiagOverlay(on) }
    }

    fun toggleFeaturePoints() {
        dispatch(EditorIntent.ToggleFeaturePoints)
        val on = _uiState.value.showFeaturePoints
        launchIoCatching { settingsRepository.setShowFeaturePoints(on) }
    }

    fun togglePlaneGrids() {
        dispatch(EditorIntent.TogglePlaneGrids)
        val on = _uiState.value.showPlaneGrids
        launchIoCatching { settingsRepository.setShowPlaneGrids(on) }
    }

    fun toggleDesignGrid() = dispatch(EditorIntent.ToggleDesignGrid)

    fun togglePoints() {
        dispatch(EditorIntent.TogglePoints)
        val on = _uiState.value.showPoints
        launchIoCatching { settingsRepository.setShowPoints(on) }
    }

    // ── Placement ─────────────────────────────────────────────────────────────

    /**
     * Before changing AR spatial placement, make sure the in-memory transform belongs to the current
     * standalone wall generation. On the first edit after a recapture, discard only stale spatial
     * fields (tone survives) and bind subsequent saves to the new canonical wall frame.
     */
    private fun prepareArPlacementEdit() {
        if (!standaloneArBackendActive) return
        val project = projectRepository.currentProject.value ?: return
        if (project.sphereSlamReferenceUri == null) return
        val generation = project.sphereSlamAnchorGeneration
        if (standaloneArPlacementGeneration != generation) {
            val current = _uiState.value.modeAdjustments[EditorMode.AR] ?: ModeAdjustment()
            dispatch(EditorIntent.SetModeAdjustment(EditorMode.AR, current.withoutSpatialPlacement()))
        }
        standaloneArPlacementGeneration = generation
    }

    /** Paint stage: the curtain moved. Held in state so it survives the touch that pulled it. */
    fun onPaintCurtainChanged(curtain: com.hereliesaz.graffitixr.common.gesture.Curtain) {
        _uiState.update { if (it.paintCurtain == curtain) it else it.copy(paintCurtain = curtain) }
    }

    /** Paint stage "show whole picture": clears the curtain. */
    fun onShowWholePicture() = onPaintCurtainChanged(com.hereliesaz.graffitixr.common.gesture.Curtain.NONE)

    /** Paint stage: a held press asks for the controls tray (event only; the tray calls [onPaintTrayConsumed]). */
    fun onPaintTrayRequested() {
        _uiState.update { it.copy(paintTrayRequested = true, paintTrayNonce = it.paintTrayNonce + 1) }
    }

    /** Paint stage: a finger went down (shows the tray) or lifted (starts its idle timer). */
    fun onPaintTouch(down: Boolean) {
        _uiState.update { it.copy(paintTrayRequested = true, paintTouching = down, paintTrayNonce = it.paintTrayNonce + 1) }
    }

    fun onPaintTrayConsumed() {
        _uiState.update { it.copy(paintTrayRequested = false, paintTouching = false) }
    }

    /** True (and the locked notice shown) when the AR placement is pinned, so Align must not move it. */
    fun arPlacementLocked(): Boolean {
        val locked = _uiState.value.modeAdjustments[EditorMode.AR]?.isTransformLocked == true
        if (locked) _uiState.update { it.copy(showLockedFeedback = true) }
        return locked
    }

    override fun onAdjustClicked() = dispatch(EditorIntent.ToggleAdjustPanel)
    fun onBalanceClicked() = dispatch(EditorIntent.ToggleColorPanel)

    override fun onDismissPanel() = dispatch(EditorIntent.DismissPanel)

    /**
     * The Reset button. Toggles between "placement flattened to identity" and "placement exactly as
     * it was before the first press" — see [EditorIntent.ToggleTransformReset]. Recorded in history
     * like any other placement change, so undo also backs it out.
     */
    override fun onResetClicked() {
        if (_uiState.value.editorMode == EditorMode.AR) prepareArPlacementEdit()
        if (isModeLocked()) {
            // The reducer refuses and raises the locked notice; history and redo stay as they are.
            dispatch(EditorIntent.ToggleTransformReset)
            return
        }
        pushHistory()
        dispatch(EditorIntent.ToggleTransformReset)
        saveProject()
        // The reset flattens (or restores) the design transform AND the active mode's placement;
        // a guest needs both, or its copy keeps the old per-mode pan/scale/rotation.
        _uiState.value.design?.let { emitOp(Op.DesignTransform(it.encodeTransform())) }
        emitModeTransform(_uiState.value.editorMode)
    }

    fun onTransformGesture(pan: Offset, zoom: Float, rotationDelta: Float) {
        // Rotation goes to the axis the double-tap cycle selected — X/Y tilt the design about its
        // width/height, Z spins it in-plane.
        val axis = _uiState.value.activeRotationAxis
        // Repositioning by hand voids any pending Reset restore: "put it back" would put it
        // somewhere the user has deliberately moved away from.
        clearTransformStash()
        updateDesign { layer ->
            val rx = if (axis == RotationAxis.X) layer.rotationX + rotationDelta else layer.rotationX
            val ry = if (axis == RotationAxis.Y) layer.rotationY + rotationDelta else layer.rotationY
            val rz = if (axis == RotationAxis.Z) layer.rotationZ + rotationDelta else layer.rotationZ
            layer.copy(scale = (layer.scale * zoom).takeIf { it.isFinite() && it > 0f } ?: layer.scale, offset = layer.offset + pan, rotationX = rx, rotationY = ry, rotationZ = rz)
        }
    }

    fun onModeTransformGesture(mode: EditorMode, pan: Offset, zoom: Float, rotationDelta: Float) {
        if (mode == EditorMode.AR) prepareArPlacementEdit()
        dispatch(EditorIntent.ApplyModeTransformGesture(mode, pan, zoom, rotationDelta))
    }

    /** Toggle the per-mode transform lock — pins/unpins the whole-design position for [mode]. */
    fun onToggleModeTransformLocked(mode: EditorMode) {
        if (mode == EditorMode.AR) prepareArPlacementEdit()
        if (mode == EditorMode.AR) rememberLockedPlacement()
        dispatch(EditorIntent.ToggleModeTransformLocked(mode))
        saveProject()
        emitModeTransform(mode)
    }

    private var arLockedAtMs: Long? = null

    /**
     * Keeps the AR placement as it was locked. Taken on unlock, but not over an earlier one when this
     * lock lasted under [SETTLED_LOCK_MS]: that is someone re-locking a knocked design before noticing,
     * and the placement worth keeping is the one from before the knock.
     */
    private fun rememberLockedPlacement() {
        val current = _uiState.value.modeAdjustments[EditorMode.AR] ?: ModeAdjustment()
        val now = System.currentTimeMillis()
        if (!current.isTransformLocked) {
            arLockedAtMs = now
            return
        }
        val lockedAt = arLockedAtMs
        if (_uiState.value.lastLockedPlacement == null || lockedAt == null || now - lockedAt >= SETTLED_LOCK_MS) {
            dispatch(EditorIntent.SetLastLockedPlacement(current))
        }
    }

    /** Puts the unlocked AR design back where it was last locked (position, size and angle), as one undo step. */
    fun restoreLockedPlacement() {
        prepareArPlacementEdit()
        val last = _uiState.value.lastLockedPlacement ?: return
        val current = _uiState.value.modeAdjustments[EditorMode.AR] ?: ModeAdjustment()
        if (current.isTransformLocked) return
        clearTransformStash()
        history.pushProperty(currentDesignSnapshot(), EditorMode.AR, current)
        updateHistoryCounts()
        dispatch(
            EditorIntent.SetModeAdjustment(
                EditorMode.AR,
                current.copy(
                    offsetX = last.offsetX, offsetY = last.offsetY, scale = last.scale,
                    rotation = last.rotation, rotationX = last.rotationX, rotationY = last.rotationY,
                ),
            ),
        )
        saveProject()
        emitModeTransform(EditorMode.AR)
    }

    override fun onGestureStart() {
        if (_uiState.value.editorMode == EditorMode.AR) prepareArPlacementEdit()
        // A gesture on a locked mode moves nothing, so it must not cost an undo step or the redo stack.
        if (!isModeLocked()) pushHistory()
        dispatch(EditorIntent.BeginGesture)
    }

    /** Whether the placement of the mode on screen is pinned. DESIGN has no mode adjustment to pin. */
    private fun isModeLocked() =
        _uiState.value.modeAdjustments[_uiState.value.editorMode]?.isTransformLocked == true

    override fun onGestureEnd() {
        // A gesture that moved nothing (a pinch given up, a touch another control took) leaves no undo step:
        // the count used to move with no edit behind it.
        history.dropIfUnchanged(currentDesignSnapshot(), _uiState.value.modeAdjustments)
        updateHistoryCounts()
        saveProject()
        dispatch(EditorIntent.SetGestureInProgress(false))
        val mode = _uiState.value.editorMode
        if (mode == EditorMode.DESIGN) {
            // The editor stores transform as scale/offset/rotationX/Y/Z rather than a Matrix, so we
            // encode them in the first 6 slots of a 16-float list (slots 6-15 are zeros).
            // applySpectatorOp must decode using the same convention.
            val layer = _uiState.value.design ?: return
            emitOp(Op.DesignTransform(layer.encodeTransform()))
        } else {
            // Outside DESIGN, a transform gesture writes to modeAdjustments, not the design layer —
            // the design's own transform is untouched, so emitting DesignTransform here always sent
            // an unchanging identity and the guest's copy of the artwork never moved. Send what
            // actually changed instead.
            val adjustment = _uiState.value.modeAdjustments[mode] ?: return
            emitOp(Op.ModeTransform(mode.name, adjustment))
        }
    }

    override fun toggleImageLock() {
        pushHistory()
        dispatch(EditorIntent.ToggleImageLock)
        saveProject()
        emitActiveLayerProps()
    }

    override fun onToggleInvert() {
        if (selectedSheetIndex() != null) {
            pushHistory()
            adjustSelectedSheet { it.copy(inverted = !it.inverted) }
            return
        }
        pushHistory()
        dispatch(EditorIntent.ToggleInvert)
        saveProject()
        emitActiveLayerProps()
    }

    override fun onCycleRotationAxis() = dispatch(EditorIntent.CycleRotationAxis)

    /**
     * Applies an AR auto-fit (the design matched to paint already on the wall) to the AR mode
     * adjustment, as one undoable step. [dx]/[dy] metres, [dThetaRad] CCW and [scaleRatio] are the
     * design's move in its CURRENT local frame. The renderer composes T(pan) · Rz(-rotation) · S(scale),
     * so the offset is rotated into the pan frame and the rotation sign flipped to match.
     * Returns whether the fit was applied (false for a pinned placement or a malformed fit). A move
     * voids a pending Reset restore, like any other direct placement edit.
     */
    fun applyArFit(dx: Float, dy: Float, dThetaRad: Float, scaleRatio: Float): Boolean {
        if (!scaleRatio.isFinite() || scaleRatio <= 0f || !dx.isFinite() || !dy.isFinite() || !dThetaRad.isFinite()) return false
        prepareArPlacementEdit()
        val cur = _uiState.value.modeAdjustments[EditorMode.AR] ?: ModeAdjustment()
        if (cur.isTransformLocked) return false
        // Applied whole: no clamp, no bounds.
        val nextScale = cur.scale * scaleRatio
        if (!nextScale.isFinite() || nextScale <= 0f) return false
        clearTransformStash()
        // Snapshot AR explicitly: the fit may land while another mode is on screen.
        history.pushProperty(currentDesignSnapshot(), EditorMode.AR, cur)
        updateHistoryCounts()
        val rendererRad = Math.toRadians(-cur.rotation.toDouble())
        val c = kotlin.math.cos(rendererRad).toFloat(); val sn = kotlin.math.sin(rendererRad).toFloat()
        val next = cur.copy(
            offsetX = cur.offsetX + c * dx - sn * dy,
            offsetY = cur.offsetY + sn * dx + c * dy,
            rotation = cur.rotation - Math.toDegrees(dThetaRad.toDouble()).toFloat(),
            scale = nextScale,
        )
        dispatch(EditorIntent.SetModeAdjustment(EditorMode.AR, next))
        saveProject()
        emitModeTransform(EditorMode.AR)
        return true
    }

    /**
     * Cycles the design's blend mode (README: Mockup visualizes blend modes on the wall photo).
     * A design property, like invert: it follows the design into every mode's canvas and export.
     */
    fun onCycleBlendMode() {
        val design = _uiState.value.design ?: return
        pushHistory()
        val next = BLEND_CYCLE[(BLEND_CYCLE.indexOf(design.blendMode) + 1) % BLEND_CYCLE.size]
        dispatch(EditorIntent.SetDesignProps(design.toLayerProps().copy(blendMode = next)))
        saveProject()
        emitActiveLayerProps()
    }

    // ── Legibility ────────────────────────────────────────────────────────────

    override fun onAdjustmentStart() {
        pushHistory()
        dispatch(EditorIntent.SetAdjustmentInProgress(true))
    }

    override fun onAdjustmentEnd() {
        dispatch(EditorIntent.SetAdjustmentInProgress(false))
        history.dropIfUnchanged(currentDesignSnapshot(), _uiState.value.modeAdjustments)
        updateHistoryCounts()
        saveProject()
        // Outside DESIGN the opacity/brightness/contrast/saturation knobs wrote the mode's
        // ModeAdjustment, not the design, so DesignProps alone never carried them to a guest.
        // Colour balance always edits the design, so its props go out in every mode.
        emitModeTransform(_uiState.value.editorMode)
        emitActiveLayerProps()
    }

    /**
     * Opacity / brightness / contrast / saturation knobs. In Design they adjust the active layer; in
     * a Mode (AR/Overlay/Mockup/Trace) they adjust the whole-design [ModeAdjustment] for that mode,
     * which always exists — so the knob works even when no layer is selected and tones the entire
     * projected design (what the user expects in a Mode). Returns true when handled as a mode adjust.
     */
    private fun dispatchModeAdjustIfInMode(field: (ModeAdjustment) -> ModeAdjustment): Boolean {
        val st = _uiState.value
        if (st.editorMode == EditorMode.DESIGN) return false
        val cur = st.modeAdjustments[st.editorMode] ?: ModeAdjustment()
        dispatch(EditorIntent.SetModeAdjustment(st.editorMode, field(cur)))
        return true
    }

    override fun onOpacityChanged(v: Float) {
        if (adjustSelectedSheet { it.copy(opacity = v) }) return
        onPlacementOpacityChanged(v)
    }

    /**
     * Opacity from a gesture on the picture itself (Paint drag, frozen two-finger drag, the fade back
     * in): always the placement's, even while the tray is pointed at one stencil sheet.
     */
    fun onPlacementOpacityChanged(v: Float) {
        if (!dispatchModeAdjustIfInMode { it.copy(opacity = v) }) dispatch(EditorIntent.SetOpacity(v))
    }

    override fun onBrightnessChanged(v: Float) {
        if (adjustSelectedSheet { it.copy(brightness = v) }) return
        if (!dispatchModeAdjustIfInMode { it.copy(brightness = v) }) dispatch(EditorIntent.SetBrightness(v))
    }

    override fun onContrastChanged(v: Float) {
        if (adjustSelectedSheet { it.copy(contrast = v) }) return
        if (!dispatchModeAdjustIfInMode { it.copy(contrast = v) }) dispatch(EditorIntent.SetContrast(v))
    }

    override fun onSaturationChanged(v: Float) {
        if (adjustSelectedSheet { it.copy(saturation = v) }) return
        if (!dispatchModeAdjustIfInMode { it.copy(saturation = v) }) dispatch(EditorIntent.SetSaturation(v))
    }

    override fun onColorBalanceRChanged(v: Float) {
        if (!adjustSelectedSheet { it.copy(colorBalanceR = v) }) dispatch(EditorIntent.SetColorBalanceR(v))
    }
    override fun onColorBalanceGChanged(v: Float) {
        if (!adjustSelectedSheet { it.copy(colorBalanceG = v) }) dispatch(EditorIntent.SetColorBalanceG(v))
    }
    override fun onColorBalanceBChanged(v: Float) {
        if (!adjustSelectedSheet { it.copy(colorBalanceB = v) }) dispatch(EditorIntent.SetColorBalanceB(v))
    }

    // ── Per-sheet adjustments (a .fux's layers) ───────────────────────────────

    /**
     * Shows one imported stencil sheet alone and points the adjustments panel at it, or (null) goes back
     * to every visible sheet and the whole design. Nothing saved changes.
     */
    fun onSelectStencilSheet(index: Int?) {
        val sheets = _uiState.value.design?.stencilSheets.orEmpty()
        val next = index?.takeIf { it in sheets.indices }
        if (next == _uiState.value.selectedStencilSheet) return
        _uiState.update {
            // Coming from All, whatever an earlier selection left behind is stale.
            val keep = it.selectedStencilSheet != null && next != null
            it.copy(selectedStencilSheet = next, soloSheetBitmap = it.soloSheetBitmap.takeIf { keep })
        }
        renderSoloSheet()
    }

    /**
     * Applies [change] to the selected sheet and re-composites. False when no sheet is selected, so the caller
     * adjusts the whole design as before. Only adjustments are per sheet: transforms stay on the design.
     */
    private fun adjustSelectedSheet(change: (StencilSheetSource) -> StencilSheetSource): Boolean {
        val index = selectedSheetIndex() ?: return false
        updateDesign {
            it.copy(stencilSheets = it.stencilSheets.mapIndexed { i, sheet -> if (i == index) change(sheet) else sheet })
        }
        recomputeDesignEffects()
        return true
    }

    /** The sheet adjustments go to, or null when they belong to the whole design. */
    private fun selectedSheetIndex(): Int? {
        val index = _uiState.value.selectedStencilSheet ?: return null
        val design = _uiState.value.design ?: return null
        return index.takeIf { it in design.stencilSheets.indices && designSourceBitmap != null }
    }

    /** A sheet's brush for compositing: its own opacity, brightness, contrast, saturation, colour balance and invert. */
    // --- Steps (tasks/step-mode.md) ---------------------------------------------------------------

    /** Everything the step highlight is drawn from; null while Steps is not on screen. */
    private data class StepKey(
        val bitmap: Bitmap,
        val design: Layer,
        val plan: StepPlan,
        val wallWidthMeters: Float?,
        val peer: Op.StepShare?,
    )

    private fun stepKey(state: EditorUiState, wallWidthMeters: Float?): StepKey? {
        if (!state.stepsShowing) return null
        val design = state.design ?: return null
        val bitmap = design.bitmap ?: return null
        // Moving, scaling or fading the picture does not change its coats.
        val coats = design.copy(
            offset = Offset.Zero, scale = 1f, rotationX = 0f, rotationY = 0f, rotationZ = 0f, opacity = 1f,
            isImageLocked = false,
        )
        return StepKey(bitmap, coats, state.stepPlan?.coatPart ?: return null, wallWidthMeters, state.stepPeer?.coatKey())
    }

    /** The peer's plan as far as cutting coats goes, so a stroke moving on recuts nothing. */
    private fun Op.StepShare.coatKey(): Op.StepShare = copy(
        linesAvailable = false, lines = true, line = 0, lineDone = emptyList(), lineTrail = emptyList(),
        linesOver = false, lineKey = "", covered = -1,
    )

    private suspend fun buildStep(key: StepKey?) {
        if (key == null) {
            stepRenderer.clear()
            _uiState.update {
                it.copy(stepSwatches = emptyList(), stepBitmap = null, stepJudge = null, stepSourceBitmap = null,
                    stepRenderedPlan = null)
            }
            return
        }
        val peer = key.peer
        if (peer != null && !StepLink.matches(peer, key.design)) {
            // The other phone's coats are not this picture's: show none, and leave its plan alone.
            if (mismatchedBitmap !== key.bitmap) {
                mismatchedBitmap = key.bitmap
                com.hereliesaz.graffitixr.design.feedback.HudMessages.show(
                    com.hereliesaz.graffitixr.design.feedback.HudMessages.appString(DesignR.string.steps_differs),
                    long = true,
                )
            }
            _uiState.update { it.copy(stepSwatches = emptyList(), stepBitmap = null, stepJudge = null, stepSourceBitmap = null,
                stepRenderedPlan = null) }
            return
        }
        mismatchedBitmap = null
        val picture = stepPictureKey(key.design)
        var plan = key.plan.forPicture(picture, StepLink.sourceOf(key.design))
        if (plan != key.plan) {
            // A new copy of the picture the phones share (the host's, arriving after its plan) keeps it.
            val shared = _uiState.value.stepPeer?.let { StepLink.plan(it, picture) }
            val next = shared ?: _uiState.value.stepPlan?.forPicture(picture, plan.source) ?: plan
            plan = next.coatPart
            // Another picture: nothing cut from the old one stays up, and progress starts again.
            _uiState.update {
                it.copy(stepPlan = next, stepSwatches = emptyList(), stepBitmap = null, stepJudge = null,
                    stepWarningSeen = peer != null, stepRenderedPlan = null)
            }
            if (peer == null) {
                saveProject()
                if (!inSharedCopy()) shareSteps()
            }
            if (plan != key.plan) return
        }
        val render = withContext(dispatchers.default) {
            try {
                stepRenderer.render(key.design, plan, key.wallWidthMeters)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("EditorViewModel", "Couldn't cut the step", e)
                null
            } catch (e: OutOfMemoryError) {
                android.util.Log.e("EditorViewModel", "Not enough memory to cut the step", e)
                null
            }
        }
        if (render == null) {
            com.hereliesaz.graffitixr.design.feedback.HudMessages.show(
                com.hereliesaz.graffitixr.design.feedback.HudMessages.appString(DesignR.string.steps_failed),
                long = true, error = true,
            )
        }
        val coats = render?.swatches?.size ?: 0
        // A picture can hold fewer tones than asked for, leaving the saved step past the end.
        if (render != null && plan.current > coats) {
            _uiState.update { it.copy(stepPlan = it.stepPlan?.goTo(coats, coats), stepRenderedPlan = null) }
            return
        }
        _uiState.update {
            it.copy(
                stepSwatches = render?.swatches.orEmpty(),
                stepBitmap = render?.layer,
                stepJudge = render?.judge,
                stepShares = render?.shares.orEmpty(),
                stepColourful = render?.colourful == true,
                stepSourceBitmap = key.bitmap,
                stepRenderedPlan = plan.takeIf { render != null },
            )
        }
    }

    /** Turns Steps on, resuming this picture's progress. */
    fun openSteps() {
        val design = _uiState.value.design ?: return
        // The highlight replaces the picture, so no single sheet is being viewed or edited.
        if (_uiState.value.selectedStencilSheet != null) onSelectStencilSheet(null)
        _uiState.update {
            val plan = (it.stepPlan ?: StepPlan()).forPicture(stepPictureKey(design), StepLink.sourceOf(design))
            // The sketch always comes first, whatever an older project had switched off.
            it.copy(stepPlan = plan.copy(on = true, lines = true), stepWarningSeen = false)
        }
        // Lines come first, and are drawn by the models: ask for them here as for the Lines view.
        val state = _uiState.value
        if (state.stepPlan?.let { !it.linesOver && it.untouched } == true) {
            offerLineModel()
        }
        saveProject()
        shareStepChange()
    }

    /** Turns Steps off; the progress stays in the project. */
    fun closeSteps() = changeSteps { it.copy(on = false) }

    fun onStepBack() {
        val state = _uiState.value
        val plan = state.stepPlan ?: return
        when {
            state.linesDue -> changeSteps { it.lineBack() }
            // Back from the first coat is back to the lines, when there are any.
            plan.current == 0 && plan.linesOver && plan.untouched && state.stepLineArt != null && state.linesApply ->
                changeSteps { it.copy(linesOver = false) }
            else -> changeSteps { it.back() }
        }
    }

    fun onStepSelected(step: Int) {
        val coats = _uiState.value.stepSwatches.size
        if (coats <= 0) return
        // From the lines a number is the way on to the coats, and ticks none of them.
        if (_uiState.value.linesDue) changeSteps { it.copy(current = step.coerceIn(0, coats), linesOver = true) }
        else changeSteps { it.goTo(step, coats) }
    }

    /** The Lines switch: on goes back to the strokes, off leaves them out. */
    fun onStepLines(on: Boolean) = changeSteps { it.copy(lines = on, linesOver = false) }

    /** A tap on the picture at pixel ([x], [y]): draw the line tapped instead. */
    fun onLineTapped(x: Float, y: Float) {
        val state = _uiState.value
        val plan = state.stepPlan ?: return
        val art = state.stepLineArt ?: return
        if (!state.linesShowing) return
        // Only what is on the wall can be tapped.
        val pass = art.strokes.getOrNull(plan.line)?.pass
        val shown = art.strokes.indices.filter {
            it != plan.line && (pass == null || it in plan.lineDone || art.strokes[it].pass == pass)
        }
        val tapped = LineHit.nearest(art, shown, x, y) ?: return
        changeSteps { it.lineTo(tapped, art.strokes.size) }
    }

    // --- Lines first: the drawing, stroke by stroke --------------------------------------------------

    /** What the drawing is made from; null while no strokes are wanted. */
    private data class LineSourceKey(
        val bitmap: Bitmap,
        val isolated: Boolean,
        val adjustments: List<Float>,
        val inverted: Boolean,
        val models: Int,
        val peer: Op.StepLines?,
    )

    private fun lineSourceKey(state: EditorUiState, models: Int): LineSourceKey? {
        val plan = state.stepPlan ?: return null
        val design = state.design ?: return null
        val bitmap = design.bitmap ?: return null
        if (!state.linesApply || !plan.lines || !plan.untouched) return null
        return LineSourceKey(
            bitmap, design.isSubjectIsolated,
            listOf(design.brightness, design.contrast, design.saturation, design.colorBalanceR, design.colorBalanceG, design.colorBalanceB),
            design.isInverted, models, if (state.stepPeer != null) peerLines else null,
        )
    }

    private suspend fun buildLines(key: LineSourceKey?) {
        if (key == null || !lineArtExtractor.hasModel) {
            lineSketch = null
            _uiState.update {
                it.copy(stepLineArt = null, stepLineBitmap = null, stepLineLayer = null, stepLinesPending = false)
            }
            return
        }
        _uiState.update {
            it.copy(stepLineArt = null, stepLineBitmap = null, stepLineLayer = null, stepLinesPending = true)
        }
        val drawing = designLineDrawing()
        val state = _uiState.value
        val peer = state.stepPeer
        val art = when {
            drawing == null -> null
            peer == null -> drawing.art
            // The hand phone shows the camera phone's strokes, never its own tracing of them.
            else -> peerLines?.takeIf { it.key == peer.lineKey }
                ?.let { LineWire.decode(it, drawing.art.width, drawing.art.height) }
        }
        if (art == null || art.strokes.isEmpty()) {
            _uiState.update { it.copy(stepLinesPending = false) }
            return
        }
        lineSketch = drawing?.sketch
        val before = state.stepPlan
        val plan = if (peer == null) before?.forLines(art.key, art.continues(before.lineKey)) else before
        _uiState.update {
            it.copy(stepPlan = plan, stepLineArt = art, stepLineBitmap = key.bitmap)
        }
        if (peer == null) {
            if (plan != before) saveProject()
            shareSteps()
        }
    }

    private data class LineViewKey(
        val art: LineArt?,
        val plan: StepPlan?,
        val bitmap: Bitmap?,
        val due: Boolean,
        val drawn: List<Boolean>,
        val follow: Boolean,
        val rotation: Float,
    )

    private fun lineViewKey(state: EditorUiState, drawn: List<Boolean>) = LineViewKey(
        state.stepLineArt, state.stepPlan, state.stepLineBitmap, state.linesDue, drawn,
        // Only the camera phone judges, and only what is on the wall now.
        state.stepPeer == null && state.editorMode == EditorMode.AR,
        state.design?.rotationZ ?: 0f,
    )

    private suspend fun drawLines(key: LineViewKey) {
        val art = key.art
        val plan = key.plan
        val bitmap = key.bitmap
        val sketch = lineSketch
        if (art == null || plan == null || bitmap == null || sketch == null || !key.due) {
            lineWatch.stop()
            _uiState.update {
                it.copy(stepLineLayer = null, stepProbes = null, stepLinesPending = it.stepLinesPending && art == null)
            }
            return
        }
        val probes = if (key.follow) lineWatch.watch(art, plan, key.rotation) else lineWatch.stop()
        val drawn = if (key.follow) lineWatch.drawn else touchDrawn(art, plan.line)
        val layer = withContext(dispatchers.default) {
            try {
                renderLines(bitmap.width, bitmap.height, sketch, art, plan, drawn)
            } catch (e: OutOfMemoryError) {
                android.util.Log.e("EditorViewModel", "Not enough memory to show the line", e)
                null
            }
        }
        _uiState.update { it.copy(stepLineLayer = layer, stepProbes = probes, stepLinesPending = false) }
    }

    /**
     * One reading of the wall along the current stroke (see [com.hereliesaz.graffitixr.common.util.StrokeFollower]).
     * A stroke seen mostly drawn is ticked and the next shown. Nothing moves without a reading.
     */
    fun onStrokeReading(reading: FloatArray?) {
        val state = _uiState.value
        val art = state.stepLineArt ?: return
        val plan = state.stepPlan ?: return
        if (reading == null || !state.linesShowing || state.stepPeer != null) return
        val covered = lineWatch.read(reading)
        lineDrawn.value = lineWatch.drawn
        // The last stroke drawn is the sketch done: painting begins.
        if (covered) changeSteps {
            val next = plan.lineCovered(art.strokes.size)
            if (next.line >= art.strokes.size) next.copy(linesOver = true) else next
        }
    }

    /**
     * A contact the locked Trace screen read, at picture pixel ([x], [y]); [down] false as it lifts. A line
     * the touches have gone over is ticked and the next shown (see [TouchFollower]).
     */
    fun onTraceTouch(id: Long, x: Float, y: Float, down: Boolean) {
        val state = _uiState.value
        val art = state.stepLineArt ?: return
        val plan = state.stepPlan ?: return
        if (state.editorMode != EditorMode.TRACE || !state.linesShowing) return
        val stroke = art.strokes.getOrNull(plan.line) ?: return
        val key = listOf(art, plan.line)
        if (key != touchKey) {
            touchKey = key
            touchFollower = TouchFollower(stroke, art.width, art.height)
        }
        val follower = touchFollower ?: return
        if (follower.touch(id, x, y)) lineDrawn.value = follower.drawn
        if (down || !follower.lift(id)) return
        touchKey = null
        touchFollower = null
        lineDrawn.value = emptyList()
        changeSteps {
            val next = plan.lineCovered(art.strokes.size)
            if (next.line >= art.strokes.size) next.copy(linesOver = true) else next
        }
    }

    private fun touchDrawn(art: LineArt, line: Int): List<Boolean> =
        touchFollower?.takeIf { touchKey == listOf(art, line) }?.drawn.orEmpty()

    fun onStepTones(count: Int) = changeSteps { it.withTones(count) }

    fun onStepCoverUnder(coverUnder: Boolean) {
        // Turning it back on before anything is painted is a new base coat: warn again.
        if (coverUnder) _uiState.update { it.copy(stepWarningSeen = false) }
        changeSteps { it.copy(coverUnder = coverUnder) }
    }

    fun onStepColours(on: Boolean) = changeSteps { it.withColours(on) }

    fun onStepKeepDoodle(on: Boolean) {
        // Turning it off before anything is painted brings back the base coat: warn again.
        if (!on) _uiState.update { it.copy(stepWarningSeen = false) }
        changeSteps { it.withKeepDoodle(on) }
    }

    fun onStepWarningSeen() = _uiState.update { it.copy(stepWarningSeen = true) }

    fun setStepWallWidth(meters: Float?) {
        // Quarter metres: the AR fit drifts by millimetres, and each change cuts the tones again.
        stepWallWidth.value = meters?.takeIf { it > 0f }?.let { (it * 4f).roundToInt().coerceAtLeast(1) / 4f }
    }

    private fun changeSteps(change: (StepPlan) -> StepPlan) {
        val plan = _uiState.value.stepPlan ?: return
        val next = change(plan)
        if (next == plan) return
        _uiState.update { it.copy(stepPlan = next) }
        stepWatch.reset()
        saveProject()
        shareStepChange()
    }

    // --- Learning in Link (protocol v13) and moving on when a coat is covered ------------------------

    /** The picture the "differs" message was last shown for. */
    private var mismatchedBitmap: Bitmap? = null
    private val stepWatch = StepHint.Watch()
    private var stepCells: Pair<List<Any>, BooleanArray?>? = null
    private val lineWatch = LineWatch()
    private var touchKey: List<Any>? = null
    private var touchFollower: TouchFollower? = null
    private val lineDrawn = MutableStateFlow<List<Boolean>>(emptyList())
    private val lineModelRevision = MutableStateFlow(0)
    private var lineSketch: Bitmap? = null
    /** Hand phone: the camera phone's strokes. */
    private var peerLines: Op.StepLines? = null
    /** Camera phone: the strokes the other phone has. */
    private var sentLines: Op.StepLines? = null

    /** A change made on this phone goes to the other one, and is now the plan the two share. */
    private fun shareStepChange(covered: Int = -1) {
        val state = _uiState.value
        if (state.stepPeer != null) {
            val plan = state.stepPlan ?: return
            val design = state.design ?: return
            StepLink.share(plan, design, state.stepPeer?.linesAvailable == true)
                ?.let { op -> _uiState.update { it.copy(stepPeer = op) } }
        }
        shareSteps(covered)
    }

    /** Sends this phone's plan to the other one; nothing outside Link. Also called when a phone joins. */
    fun shareSteps(covered: Int = -1) {
        if (!opEmitter.hasSession()) return
        val state = _uiState.value
        val plan = state.stepPlan ?: return
        val design = state.design ?: return
        // The hand phone keeps what the camera phone told it; the camera phone says what it has, and sends it.
        val art = state.stepLineArt.takeIf { state.stepPeer == null && state.linesApply }
        val lines = art?.let { LineWire.encode(it) }
        if (lines != null && lines != sentLines) {
            sentLines = lines
            emitOp(lines)
        }
        val available = state.stepPeer?.linesAvailable ?: (lines != null)
        emitOp((StepLink.share(plan, design, available) ?: return).copy(covered = covered))
    }

    /** A phone joined: it has none of this yet. */
    fun onPeerJoined() {
        sentLines = null
        shareSteps()
    }

    /** Link ended on the hand phone: the plan is its own again. */
    fun forgetStepPeer() {
        peerLines = null
        sentLines = null
        _uiState.update { it.copy(stepPeer = null) }
    }

    /**
     * One reading of the engine's painted grid (see [StepHint]), taken while Learning shows. A coat it
     * sees covered is ticked and the next shown. Nothing moves where the grid cannot judge, and not on the
     * hand phone, which follows the camera phone.
     */
    suspend fun checkStepCover(grid: ByteArray?) {
        val state = _uiState.value
        val plan = state.stepPlan ?: return
        val design = state.design ?: return
        val bitmap = design.bitmap ?: return
        // Only while the coat is on the wall, and only where its colour is the final one.
        if (state.stepLayer == null) return
        val judge = state.stepJudge ?: return
        val coats = state.stepSwatches.size
        if (grid == null || grid.size < 2 || !StepHint.cutFor(plan.coatPart, state.stepRenderedPlan) || plan.current >= coats ||
            state.stepWarningDue || state.linesDue || state.stepLinesPending
        ) return
        val columns = grid[0].toInt()
        val rows = grid[1].toInt()
        val key = listOf<Any>(judge, columns, rows, design.rotationZ)
        val cells = stepCells?.takeIf { it.first == key }?.second ?: withContext(dispatchers.default) {
            StepHint.cells(columns, rows, bitmap.width, bitmap.height, design.rotationZ) { x, y ->
                val mx = (x.toLong() * judge.width / bitmap.width).toInt()
                val my = (y.toLong() * judge.height / bitmap.height).toInt()
                (judge.getPixel(mx, my) ushr 24) >= 128
            }
        }.also { stepCells = key to it }
        // The plan moved on while the cells were being worked out: this reading is the old coat's.
        if (_uiState.value.stepPlan != plan) return
        val coat = listOf(plan.picture, plan.tones, plan.colours, plan.keepDoodle, plan.current, plan.coverUnder)
        if (!stepWatch.covered(coat, cells?.let { StepHint.share(grid, it) })) return
        stepWatch.reset()
        _uiState.update { it.copy(stepPlan = plan.markDone(coats)) }
        announceCovered(plan.current)
        saveProject()
        shareStepChange(covered = plan.current)
    }

    private fun announceCovered(step: Int) = com.hereliesaz.graffitixr.design.feedback.HudMessages.show(
        com.hereliesaz.graffitixr.design.feedback.HudMessages.appString(DesignR.string.steps_covered).format(step + 1),
    )

    /**
     * A peer's plan turning Learning on ends Freeze before it is applied, so it is not held with the other
     * edits: Learning and Freeze are never on together.
     */
    private fun unfreezeForSteps(op: Op) {
        if (op !is Op.StepShare || !op.on || !StepLink.plausible(op)) return
        val state = _uiState.value
        val design = state.design ?: return
        val locked = state.modeAdjustments[EditorMode.AR]?.isTransformLocked == true
        if (state.editorMode != EditorMode.TRACE &&
            stepsApply(state.editorMode, true, locked) && StepLink.matches(op, design)
        ) setFrozen(false)
    }

    private fun sheetPaint(sheet: StencilSheetSource): Paint {
        // The same matrix the whole design is toned with, so both apply the adjustments in one order.
        val matrix = android.graphics.ColorMatrix(
            createColorMatrix(
                saturation = sheet.saturation,
                contrast = sheet.contrast,
                brightness = sheet.brightness,
                colorBalanceR = sheet.colorBalanceR,
                colorBalanceG = sheet.colorBalanceG,
                colorBalanceB = sheet.colorBalanceB,
                isInverted = sheet.inverted,
            ).values
        )
        return Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(matrix)
            alpha = (sheet.opacity.coerceIn(0f, 1f) * 255f).toInt()
        }
    }

    /**
     * First-run doodle demo: on the scribble->artwork swap, pre-set the adjustment knobs to values
     * that read well against the wall. A starting point the user then fine-tunes — not a hard grade.
     */
    fun autoTuneActiveLayer(wall: com.hereliesaz.graffitixr.common.util.ImageStats?) {
        if (wall == null) return
        val projectId = _uiState.value.projectId ?: return
        val design = _uiState.value.design ?: return
        val bitmap = design.bitmap ?: return
        viewModelScope.launch(dispatchers.default) {
            val t = computeAutoTune(wall, bitmap.imageStats())
            withContext(dispatchers.main) {
                // The stats took a while: tune only the picture they were taken from.
                if (!isCurrentProject(projectId) || _uiState.value.design?.id != design.id ||
                    _uiState.value.design?.uri != design.uri
                ) return@withContext
                // One undoable step, persisted and sent to co-op peers like any tone edit — the
                // setters below only dispatch; the controls' start/end hooks are what normally
                // record, save and emit, and they never run for this programmatic tune.
                pushHistory()
                onOpacityChanged(t.opacity)
                onBrightnessChanged(t.brightness)
                onContrastChanged(t.contrast)
                onSaturationChanged(t.saturation)
                onColorBalanceRChanged(t.colorBalanceR)
                onColorBalanceGChanged(t.colorBalanceG)
                onColorBalanceBChanged(t.colorBalanceB)
                saveProject()
                emitModeTransform(_uiState.value.editorMode)
                emitActiveLayerProps()
            }
        }
    }

    override fun onFeedbackShown() = dispatch(EditorIntent.FeedbackShown)
    override fun onLockedFeedbackShown() = dispatch(EditorIntent.LockedFeedbackShown)

    // ── Co-op ─────────────────────────────────────────────────────────────────

    /** Re-pushes the design's props and transform to guests after an undo/redo. */
    private fun emitDesignResync(design: Layer?) {
        design ?: return
        emitOp(Op.DesignProps(design.toLayerProps()))
        emitOp(Op.DesignTransform(design.encodeTransform()))
    }

    /** Emits [mode]'s whole-design adjustment to co-op peers; a no-op for DESIGN, which has none. */
    private fun emitModeTransform(mode: EditorMode) {
        if (mode == EditorMode.DESIGN) return
        val adjustment = _uiState.value.modeAdjustments[mode] ?: ModeAdjustment()
        emitOp(Op.ModeTransform(mode.name, adjustment))
    }

    /** Emits a co-op props change for the design, if there is one. */
    private fun emitActiveLayerProps() {
        _uiState.value.design?.let { emitOp(Op.DesignProps(it.toLayerProps())) }
    }

    private fun Layer.encodeTransform() = listOf(
        scale, offset.x, offset.y, rotationX, rotationY, rotationZ,
        0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f
    )

    private fun Layer.toLayerProps() = LayerProps(
        isVisible = isVisible,
        opacity = opacity,
        brightness = brightness,
        contrast = contrast,
        saturation = saturation,
        colorBalanceR = colorBalanceR,
        colorBalanceG = colorBalanceG,
        colorBalanceB = colorBalanceB,
        isImageLocked = isImageLocked,
        isInverted = isInverted,
        blendMode = blendMode
    )

    // Freeze (the touch lock) holds every incoming Link op: the artist is tracing or painting from a
    // design that must not move under them. Held in arrival order and applied on unlock. A session can
    // send for hours meanwhile and the transport's queue limits end where an op is handed over here, so
    // a newer op replaces the held ones it makes redundant: the queue never outgrows one of each kind.
    private val heldOps = ArrayDeque<HeldOp>()
    private var frozen = false

    /**
     * [edit] is set for a guest's edit on the host, null for a host's op on a guest. [drop] releases
     * whatever else remembers an op that will now never be applied.
     */
    private class HeldOp(val op: Op, val edit: HeldGuestEdit?, val drop: () -> Unit, val apply: () -> Unit) {
        fun replaces(old: HeldOp): Boolean {
            if (subsumedBy(op)?.invoke(old.op) != true) return false
            val new = edit ?: return old.edit == null
            val held = old.edit ?: return false
            // The two AR backends keep their placements in different slots.
            return new.projectId == held.projectId &&
                (op !is Op.ModeTransform || new.standalone == held.standalone)
        }
    }

    internal val heldOpCount: Int get() = synchronized(heldOps) { heldOps.size }

    /** Not the authoring ops this app ignores, nor a mode it does not have: either would pile up. */
    private fun Op.isHoldable(): Boolean = when (this) {
        is Op.StrokeComplete, is Op.TextContentChange -> false
        is Op.ModeTransform -> EditorMode.entries.any { it.name == mode }
        else -> true
    }

    /** Freeze on or off; off applies whatever Link delivered meanwhile, in order. */
    fun setFrozen(on: Boolean) {
        val release = synchronized(heldOps) {
            frozen = on
            if (on) emptyList() else heldOps.toList().also { heldOps.clear() }
        }
        release.forEach { it.apply() }
    }

    /** Applies [held] now, or on unlock if frozen. */
    private fun unlessFrozen(held: HeldOp) {
        val now = synchronized(heldOps) {
            if (frozen && held.op.isHoldable()) {
                val old = heldOps.filter { held.replaces(it) }
                heldOps.removeAll(old.toSet())
                old.forEach { it.drop() }
                heldOps.addLast(held)
            }
            !frozen
        }
        if (now) held.apply()
    }

    /**
     * A host op for this guest, held while frozen. Called on the session thread. The op belongs to
     * the shared copy open when it arrived: with anything else open it is dropped, so a host's
     * artwork can never land on one of the guest's own projects.
     */
    fun receiveSpectatorOp(op: Op) {
        val target = projectRepository.currentProject.value ?: return
        if (!projectManager.isSpectatorProject(target.id)) return
        viewModelScope.launch(dispatchers.main) {
            unfreezeForSteps(op)
            unlessFrozen(HeldOp(op, edit = null, drop = { sentOps.remove(op) }) {
                val now = projectRepository.currentProject.value
                if (now?.id == target.id && now.snapshotId == target.snapshotId &&
                    _uiState.value.projectId == target.id
                ) {
                    if (!sentOps.remove(op)) rebaseHistory(op)
                    applySpectatorOp(op)
                }
            })
        }
    }

    /**
     * Carries a host edit into the guest's undo/redo entries, only for the values it changes, so a
     * later Undo takes back the guest's own edit and not the host's newer one.
     */
    private fun rebaseHistory(op: Op) {
        val design = currentDesignSnapshot()
        when (op) {
            is Op.ModeTransform -> {
                val mode = runCatching { EditorMode.valueOf(op.mode) }.getOrNull() ?: return
                val before = _uiState.value.modeAdjustments[mode] ?: ModeAdjustment()
                rewriteHistory { command ->
                    val old = command.oldModeAdjustment
                    if (command.oldMode != mode || old == null) command
                    else command.copy(oldModeAdjustment = rebased(old, before, op.adjustment))
                }
            }
            is Op.DesignTransform -> {
                if (design == null || op.matrix.size < 6) return
                val (scale, x, y, rx, ry) = op.matrix
                val rz = op.matrix[5]
                rewriteHistory { command ->
                    command.copy(oldDesign = command.oldDesign?.let {
                        it.copy(
                            scale = changed(design.scale, scale, it.scale),
                            offset = changed(design.offset, Offset(x, y), it.offset),
                            rotationX = changed(design.rotationX, rx, it.rotationX),
                            rotationY = changed(design.rotationY, ry, it.rotationY),
                            rotationZ = changed(design.rotationZ, rz, it.rotationZ),
                        )
                    })
                }
            }
            is Op.DesignProps -> {
                val before = design?.toLayerProps() ?: return
                val after = op.props
                rewriteHistory { command ->
                    command.copy(oldDesign = command.oldDesign?.let {
                        it.copy(
                            isVisible = changed(before.isVisible, after.isVisible, it.isVisible),
                            opacity = changed(before.opacity, after.opacity, it.opacity),
                            brightness = changed(before.brightness, after.brightness, it.brightness),
                            contrast = changed(before.contrast, after.contrast, it.contrast),
                            saturation = changed(before.saturation, after.saturation, it.saturation),
                            colorBalanceR = changed(before.colorBalanceR, after.colorBalanceR, it.colorBalanceR),
                            colorBalanceG = changed(before.colorBalanceG, after.colorBalanceG, it.colorBalanceG),
                            colorBalanceB = changed(before.colorBalanceB, after.colorBalanceB, it.colorBalanceB),
                            isImageLocked = changed(before.isImageLocked, after.isImageLocked, it.isImageLocked),
                            isInverted = changed(before.isInverted, after.isInverted, it.isInverted),
                            blendMode = changed(before.blendMode, after.blendMode, it.blendMode),
                        )
                    })
                }
            }
            // Another picture: the old entries describe one the host no longer shows.
            is Op.DesignReplace -> if (design?.id != op.design.id) forgetHistory()
            is Op.DesignCleared -> forgetHistory()
            else -> Unit
        }
    }

    private fun forgetHistory() {
        history.clear()
        updateHistoryCounts()
    }

    private fun <T> changed(before: T, after: T, entry: T): T = if (before == after) entry else after

    private fun rebased(entry: ModeAdjustment, before: ModeAdjustment, after: ModeAdjustment) = entry.copy(
        offsetX = changed(before.offsetX, after.offsetX, entry.offsetX),
        offsetY = changed(before.offsetY, after.offsetY, entry.offsetY),
        scale = changed(before.scale, after.scale, entry.scale),
        rotation = changed(before.rotation, after.rotation, entry.rotation),
        rotationX = changed(before.rotationX, after.rotationX, entry.rotationX),
        rotationY = changed(before.rotationY, after.rotationY, entry.rotationY),
        brightness = changed(before.brightness, after.brightness, entry.brightness),
        contrast = changed(before.contrast, after.contrast, entry.contrast),
        saturation = changed(before.saturation, after.saturation, entry.saturation),
        opacity = changed(before.opacity, after.opacity, entry.opacity),
        isInverted = changed(before.isInverted, after.isInverted, entry.isInverted),
        isTransformLocked = changed(before.isTransformLocked, after.isTransformLocked, entry.isTransformLocked),
    )

    /**
     * Host side of co-op v4: apply an edit a guest made, as if it were a local edit — undoable,
     * persisted, and emitted HERE, on the main thread, in the same stream as the host's own edits.
     * Emitting at apply time (not when the frame arrived on the session thread) is what makes the
     * host's send order equal its apply order, so host and guest converge when both edit at once.
     *
     * Undo snapshots the mode the op touches, not the host's active mode. A DesignBitmapReplace is
     * applied but not made undoable: history snapshots strip the bitmap and compare URIs, so an undo
     * entry for it would restore nothing.
     *
     * [hostedArStandalone]: whether the session was hosted on standalone SphereSLAM. A guest's AR
     * placement is in that backend's frame, so it belongs in that backend's persisted slot. When the
     * slot the editor currently exposes is the OTHER one (the host is in another mode, so the
     * standalone slot is not swapped in), the placement is written straight to the hosted slot
     * instead — not undoable from here, since undo only covers the exposed slot.
     *
     * While frozen nothing on screen moves, but the edit is stored at once: the guest has already
     * been told it arrived, so it must survive this device dying before the unlock.
     *
     * A guest's [Op.WallWidth] (its Measure Save) is project data, not an editor edit: it is
     * persisted to the authoritative project and rebroadcast once written, with no undo entry
     * (Measure's own Save is not undoable either).
     */
    fun applyGuestOp(op: Op, hostedArStandalone: Boolean = standaloneArBackendActive) {
        unfreezeForSteps(op)
        if (synchronized(heldOps) { frozen }) {
            val target = _uiState.value.projectId ?: return
            if (!op.isHoldable()) return
            val edit = HeldGuestEdit(target, op, hostedArStandalone)
            heldGuestEdits += edit
            viewModelScope.launch(dispatchers.main) {
                editorSaveMutex.withLock {
                    if (edit.superseded) return@withLock
                    withContext(dispatchers.io) {
                        try {
                            projectRepository.updateStoredProject(target) {
                                it.withGuestEdit(op, hostedArStandalone)
                            }
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            android.util.Log.e("EditorViewModel", "held guest edit save failed", e)
                        }
                    }
                }
            }
            unlessFrozen(HeldOp(op, edit, drop = { edit.superseded = true; heldGuestEdits -= edit }) {
                heldGuestEdits -= edit
                if (_uiState.value.projectId == target) applyGuestOp(op, hostedArStandalone)
            })
            return
        }
        if (op is Op.StepShare) {
            applyGuestSteps(op)
            return
        }
        if (op is Op.WallWidth) {
            persistWallWidth(op.meters) { emitOp(op) }
            return
        }
        if (op is Op.SurfaceOutline) {
            persistSurfaceOutline(op.points) { emitOp(op) }
            return
        }
        if (op is Op.ModeTransform && op.mode == EditorMode.AR.name && hostedArStandalone != standaloneArBackendActive) {
            persistHiddenArSlot(op.adjustment, standalone = hostedArStandalone)
            emitOp(op)
            return
        }
        when (op) {
            is Op.ModeTransform -> runCatching { EditorMode.valueOf(op.mode) }.getOrNull()?.let { mode ->
                history.pushProperty(
                    currentDesignSnapshot(), mode, _uiState.value.modeAdjustments[mode] ?: ModeAdjustment(),
                )
                updateHistoryCounts()
            }
            is Op.DesignBitmapReplace -> Unit
            else -> pushHistory()
        }
        applySpectatorOp(op) {
            saveProject()
            emitOp(op)
        }
    }

    /** A hand phone's Done, Back or other Learning change. One cut from another picture is corrected. */
    private fun applyGuestSteps(op: Op.StepShare) {
        if (!StepLink.plausible(op)) return
        val design = _uiState.value.design
        if (design != null && !StepLink.matches(op, design)) {
            shareSteps()
            return
        }
        val picture = design?.let(::stepPictureKey) ?: _uiState.value.stepPlan?.picture.orEmpty()
        val own = _uiState.value.stepPlan
        var plan = StepLink.plan(op, picture)
        // Its stroke numbers mean something only against this phone's strokes.
        val stale = own != null && op.lineKey != own.lineKey
        if (stale) {
            plan = plan.copy(line = own!!.line, lineDone = own.lineDone, lineTrail = own.lineTrail, lineKey = own.lineKey)
        }
        _uiState.update { it.copy(stepPlan = plan, stepWarningSeen = true) }
        stepWatch.reset()
        persistStepPlan(plan)
        if (stale) onPeerJoined() else emitOp(op)
    }

    /**
     * Write a co-op [Op.WallWidth] into the current project (the host's authoritative one, or a
     * guest's spectator copy). The AR screen reads `wallWidthMeters` from the project flow, so this
     * is all a peer's Measure result needs to show up. [onWritten] runs only if it was written.
     */
    private fun persistWallWidth(meters: Float, onWritten: () -> Unit = {}) =
        persistProjectField("wall width", onWritten) { it.copy(wallWidthMeters = meters) }

    /** Write a co-op [Op.SurfaceOutline] into the current project; same contract as [persistWallWidth]. */
    private fun persistSurfaceOutline(points: List<Float>, onWritten: () -> Unit = {}) =
        // A peer's outline is in the host's frame; this device's earth-frame record described its own, so it goes.
        persistProjectField("surface outline", onWritten) {
            it.copy(
                surfaceOutline = points,
                surfaceOutlineEarthFrame = emptyList(),
                surfaceOutlineCloudAnchorId = null,
                surfaceOutlineCloudHostedAtMillis = 0L,
                surfaceOutlineCloudTtlDays = 0,
            )
        }

    /** Write the shared Learning plan onto the project it arrived for. */
    private fun persistStepPlan(plan: StepPlan, onWritten: () -> Unit = {}) =
        persistProjectField("Learning plan", onWritten) { it.copy(stepPlan = plan) }

    private fun persistProjectField(
        label: String,
        onWritten: () -> Unit,
        edit: (com.hereliesaz.graffitixr.common.model.GraffitiProject) -> com.hereliesaz.graffitixr.common.model.GraffitiProject,
    ) {
        val projectId = _uiState.value.projectId ?: return
        viewModelScope.launch(dispatchers.main) {
            var applied = false
            editorSaveMutex.withLock {
                withContext(dispatchers.io) {
                    try {
                        projectRepository.updateProject { current ->
                            if (current.id != projectId) {
                                current
                            } else {
                                applied = true
                                edit(current).copy(lastModified = System.currentTimeMillis())
                            }
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        applied = false
                        android.util.Log.e("EditorViewModel", "co-op $label save failed", e)
                    }
                }
            }
            if (applied) onWritten()
        }
    }

    /** Write [adjustment] into the AR slot the editor is not exposing; see [applyGuestOp]. */
    private fun persistHiddenArSlot(adjustment: ModeAdjustment, standalone: Boolean) {
        val projectId = _uiState.value.projectId ?: return
        viewModelScope.launch(dispatchers.main) {
            editorSaveMutex.withLock {
                withContext(dispatchers.io) {
                    try {
                        projectRepository.updateProject { current ->
                            when {
                                current.id != projectId -> current
                                standalone -> current.copy(
                                    sphereSlamModeAdjustment = adjustment,
                                    // Authored in the live session's frame: the current wall generation.
                                    sphereSlamPlacementAnchorGeneration =
                                        if (current.sphereSlamReferenceUri != null) {
                                            current.sphereSlamAnchorGeneration
                                        } else {
                                            current.sphereSlamPlacementAnchorGeneration
                                        },
                                    lastModified = System.currentTimeMillis(),
                                )
                                else -> current.copy(
                                    modeAdjustments = current.modeAdjustments + (EditorMode.AR.name to adjustment),
                                    lastModified = System.currentTimeMillis(),
                                )
                            }
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        android.util.Log.e("EditorViewModel", "guest AR placement save failed", e)
                    }
                }
            }
        }
    }

    /**
     * Applies a remote Op received from the host, without echoing it back through opEmitter.
     * [onApplied] runs once the op's state is in place (after the async decode, for a bitmap op).
     */
    fun applySpectatorOp(op: Op, onApplied: () -> Unit = {}) {
        when (op) {
            is Op.DesignReplace -> {
                peerDesignSeq.incrementAndGet() // a pending peer decode must not land over this
                val shown = _uiState.value.design
                if (shown?.id != op.design.id || shown.uri != op.design.uri) {
                    // Another picture: the old one's source must not be what effects render from.
                    projectLoadJob?.cancel()
                    designEffectJob?.cancel()
                    designSourceBitmap = null
                }
                // The sender's original is a path on the sender's phone.
                dispatch(EditorIntent.RestoreDesign(op.design.copy(
                    originalUri = shown?.takeIf { it.uri == op.design.uri }?.originalUri,
                )))
            }
            is Op.DesignCleared -> {
                peerDesignSeq.incrementAndGet()
                projectLoadJob?.cancel()
                designEffectJob?.cancel()
                designSourceBitmap = null
                onSelectStencilSheet(null)
                dispatch(EditorIntent.RestoreDesign(null))
            }
            is Op.DesignTransform -> {
                // The host encodes transform as [scale, offsetX, offsetY, rotX, rotY, rotZ, 0...0].
                if (op.matrix.size >= 6) {
                    dispatch(EditorIntent.SetDesignTransform(
                        scale = op.matrix[0],
                        offset = Offset(op.matrix[1], op.matrix[2]),
                        rx = op.matrix[3], ry = op.matrix[4], rz = op.matrix[5],
                    ))
                }
            }
            is Op.ModeTransform -> {
                runCatching { EditorMode.valueOf(op.mode) }.getOrNull()?.let { mode ->
                    dispatch(EditorIntent.SetModeAdjustment(mode, op.adjustment))
                }
            }
            is Op.DesignProps -> dispatch(EditorIntent.SetDesignProps(op.props))
            is Op.StepLines -> if (LineWire.plausible(op)) {
                peerLines = op
                if (!lineArtExtractor.isModelReady) offerLineModel()
                lineModelRevision.value++
            }
            is Op.StepShare -> if (StepLink.plausible(op)) {
                val picture = _uiState.value.design?.let(::stepPictureKey) ?: ""
                if (op.covered >= 0 && op != _uiState.value.stepPeer) announceCovered(op.covered)
                // The base-coat warning was answered on the phone that opened Learning.
                _uiState.update {
                    it.copy(stepPeer = op, stepPlan = StepLink.plan(op, picture), stepWarningSeen = true)
                }
                persistStepPlan(StepLink.plan(op, picture), onApplied)
                return // onApplied runs once the plan is written
            }
            is Op.WallWidth -> {
                persistWallWidth(op.meters, onApplied)
                return // onApplied runs once the width is written
            }
            is Op.SurfaceOutline -> {
                persistSurfaceOutline(op.points, onApplied)
                return // onApplied runs once the outline is written
            }
            is Op.DesignBitmapReplace -> {
                if (_uiState.value.design == null) return
                // Bound now: by the time the pixels are decoded another project may be open.
                val projectId = _uiState.value.projectId ?: return
                // Decodes run concurrently and finish in any order: only the newest peer design op
                // may land (an older decode finishing last would otherwise win).
                val seq = peerDesignSeq.incrementAndGet()
                viewModelScope.launch(dispatchers.default) {
                    // Cap the decoded bitmap at 2x the longest screen edge — plenty for an image
                    // that rasterises to a screen quad, and it stops a peer accidentally shipping a
                    // giant PNG from OOMing the guest.
                    val metrics = context.resources.displayMetrics
                    val maxDim = maxOf(metrics.widthPixels, metrics.heightPixels) * 2
                    val decoded = com.hereliesaz.graffitixr.common.util.decodeBoundedBitmap(op.png, maxDim) ?: run {
                        android.util.Log.w(
                            "EditorViewModel",
                            "DesignBitmapReplace: decode returned null (bytes=${op.png.size})"
                        )
                        return@launch
                    }
                    if (!isCurrentProject(projectId)) return@launch
                    // Persist like the local import path: bitmap is @Transient, so without a saved
                    // artifact and URI the peer's pixels vanish on the next reload.
                    var writtenPath: String? = null
                    val localUri = try {
                        withContext(dispatchers.io) {
                            val path = projectRepository.saveArtifact(
                                projectId, "design_${UUID.randomUUID()}.png", op.png,
                            )
                            writtenPath = path
                            "file://$path".toUri()
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        android.util.Log.w("EditorViewModel", "DesignBitmapReplace: persist failed", e)
                        null
                    }
                    withContext(dispatchers.main) {
                        if (!isCurrentProject(projectId)) {
                            // Nothing references it, and it must not paint what is open now.
                            writtenPath?.let { runCatching { File(it).delete() } }
                            return@withContext
                        }
                        if (seq != peerDesignSeq.get()) {
                            onApplied() // superseded by a newer peer op; the op itself is done
                            return@withContext
                        }
                        val persisted = localUri != null
                        // The peer ships rendered pixels, so they are the new effect source and the
                        // effects that produced them must not be applied to them a second time.
                        projectLoadJob?.cancel()
                        designEffectJob?.cancel()
                        designSourceBitmap = decoded
                        onSelectStencilSheet(null)
                        val replacedUri = _uiState.value.design?.uri
                        if (persisted && inSharedCopy()) {
                            // Older steps on this picture now mean these pixels, or Undo would
                            // bring back the ones the host replaced.
                            rewriteHistory { command ->
                                val old = command.oldDesign
                                if (old == null || old.uri != replacedUri) command
                                else command.copy(oldDesign = old.copy(
                                    uri = localUri, originalUri = null, isSketch = false, isSubjectIsolated = false,
                                    isStencil = old.isStencil && old.stencilSheets.isNotEmpty(),
                                ))
                            }
                        }
                        updateDesign { d ->
                            d.copy(
                                bitmap = decoded,
                                uri = if (persisted) localUri else d.uri,
                                // The host's pixels are another picture than any original held here.
                                originalUri = null,
                                isSketch = false,
                                isSubjectIsolated = false,
                                isStencil = d.isStencil && d.stencilSheets.isNotEmpty(),
                            )
                        }
                        onApplied()
                        if (persisted) {
                            localUri?.path?.let { writtenDesignPaths += it }
                            // Prune only after project.json points at the new file, so a crash in
                            // between never leaves the saved project referencing a deleted one.
                            saveProject { saved -> if (saved) pruneSupersededDesignFiles() }
                        }
                    }
                }
                return // onApplied runs after the decode, above
            }
            // Authoring ops a peer running the design-side build may still send. This app no longer
            // edits pixels or text, so there is nothing to apply — accepted and ignored rather than
            // breaking the session over a frame it merely doesn't use.
            is Op.StrokeComplete -> return
            is Op.TextContentChange -> return
        }
        onApplied()
    }

    /**
     * Deletes design files this device wrote for earlier imports and peer DesignBitmapReplace ops
     * that nothing points at any more: not the live design, not the persisted manifest, and no
     * undo/redo entry (undo reloads a changed image from its URI, so a referenced file must
     * survive). A still-referenced file stays tracked and is retried after the next save.
     */
    private fun pruneSupersededDesignFiles() {
        val live = _uiState.value.design
        val persisted = projectRepository.currentProject.value?.design
        val kept = setOfNotNull(
            live?.uri?.path, live?.originalUri?.path, persisted?.uri?.path, persisted?.originalUri?.path,
        )
        val stale = writtenDesignPaths.filter { path ->
            path !in kept && !history.referencesDesign { it.uri?.path == path || it.originalUri?.path == path }
        }
        if (stale.isEmpty()) return
        writtenDesignPaths -= stale.toSet()
        viewModelScope.launch(dispatchers.io) {
            stale.forEach { path -> runCatching { File(path).delete() } }
        }
    }

    // ── Internals ─────────────────────────────────────────────────────────────

    /** Ships the design's pixels to the co-op session, encoding them only when one exists. */
    private fun emitDesignPixels(bitmap: Bitmap) {
        if (!opEmitter.hasSession()) return
        outgoing.trySend { opEmitter.emit(Op.DesignBitmapReplace(ImageUtils.bitmapToByteArray(bitmap))) }
    }

    private fun updateDesign(transform: (Layer) -> Layer) {
        _uiState.update { state -> state.copy(design = state.design?.let(transform)) }
    }

    /**
     * Voids a pending Reset restore. The reducer does this for the intents it owns; this is for the
     * paths that mutate the design directly (gesture transform, Align).
     */
    private fun clearTransformStash() {
        if (_uiState.value.transformStash != null) _uiState.update { it.copy(transformStash = null) }
    }

    /**
     * MVI dispatch: apply a state-only [EditorIntent] through the pure [EditorReducer]. Side
     * effects (history, persistence, co-op op emission) are orchestrated by the caller around
     * this call — the reducer itself stays pure.
     */
    private fun dispatch(intent: EditorIntent) {
        _uiState.update { EditorReducer.reduce(it, intent) }
    }

    /**
     * Fire-and-forget IO, guarded against an uncaught exception crashing the app. Used by the
     * simple settings-persistence calls (toggleHandedness and friends) which have no result the
     * caller waits on and nowhere else to route a failure — unlike saveProject/setBackgroundImage
     * etc., which surface failure to the user because their result matters to what's on screen.
     */
    private fun launchIoCatching(block: suspend () -> Unit) {
        viewModelScope.launch(dispatchers.io) {
            try {
                block()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("EditorViewModel", "Unhandled failure in background IO", e)
            }
        }
    }

}

/** Blend modes offered by [EditorViewModel.onCycleBlendMode], Normal first. */
private val BLEND_CYCLE = listOf(
    androidx.compose.ui.graphics.BlendMode.SrcOver,
    androidx.compose.ui.graphics.BlendMode.Multiply,
    androidx.compose.ui.graphics.BlendMode.Screen,
    androidx.compose.ui.graphics.BlendMode.Overlay,
    androidx.compose.ui.graphics.BlendMode.Darken,
    androidx.compose.ui.graphics.BlendMode.Lighten,
)

/** Longest side, in pixels, a design (or wall photo) is decoded to. */
private const val MAX_DESIGN_DIMENSION = 2048

/** How many of this guest's unechoed ops are remembered. */
private const val MAX_SENT_OPS = 64

/** The longest side an imported stencil sheet is ever decoded at. */
private const val MAX_SHEET_DIMENSION = 2048

/** Subject isolation found nothing to cut out. */
private const val NO_SUBJECT_MESSAGE = "Couldn't isolate a subject in this image."

/** Larger files are re-encoded rather than copied: they are read whole to clean them. */
private const val MAX_ORIGINAL_BYTES = 64 * 1024 * 1024
