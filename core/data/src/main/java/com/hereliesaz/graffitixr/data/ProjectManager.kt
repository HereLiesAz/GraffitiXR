package com.hereliesaz.graffitixr.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode
import com.hereliesaz.graffitixr.common.model.*
import com.hereliesaz.graffitixr.common.model.BlendMode as ModelBlendMode
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

interface UriProvider {
    fun getUriForFile(file: File): Uri
}

class DefaultUriProvider @Inject constructor() : UriProvider {
    override fun getUriForFile(file: File): Uri {
        return Uri.fromFile(file)
    }
}

@Singleton
class ProjectManager @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val uriProvider: UriProvider,
    private val projectRepositoryProvider: Provider<ProjectRepository>
) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        // CaptureEnvironment's attitude/location groups use Float.NaN/Double.NaN as the documented
        // "not measured" sentinel (azimuthDeg, bearingDeg, speedMps, altitudeM, ...) and those fields
        // are genuinely NaN at runtime whenever a capture has, say, a GPS fix but no bearing (a user
        // standing still). kotlinx.serialization throws by default on encoding a non-finite float —
        // without this flag, saving that ordinary project crashes instead of persisting.
        allowSpecialFloatingPointValues = true
    }

    /**
     * Held while project files are written, renamed or deleted, and while they are zipped, so an
     * archive never races a save that replaces the manifest or prunes a file it lists. Every guarded
     * section is blocking code (no suspension point) and takes no other lock inside it.
     */
    private val fileLock = Any()

    private val createdAtMs = System.currentTimeMillis()
    private val staleWorkSwept = java.util.concurrent.atomic.AtomicBoolean(false)

    companion object {
        private const val SPECTATOR_PREFIX = "coop_"

        /** In a spectator copy: the manifest as the host sent it, to see what the guest changed. */
        private const val SPECTATOR_BASELINE = "coop_baseline.json"
        /** In a spectator copy: present once the guest made an edit no host will keep. */
        private const val SPECTATOR_EDITED = "coop_edited"

        /** The last manifest before the current one, and the original of one that had to be repaired. */
        private const val MANIFEST_BACKUP = "project.json.bak"
        private const val MANIFEST_DAMAGED = "project.json.damaged"

        /** A capture's unfinished close-ups (feature/ar `PendingCloseUps`): device-local, never archived. */
        private const val PENDING_WORK_PREFIX = "closeups_"

        /** Device-local bookkeeping that never goes into an archive. */
        private val LOCAL_ONLY_FILES =
            setOf("project.json", MANIFEST_BACKUP, MANIFEST_DAMAGED, SPECTATOR_BASELINE, SPECTATOR_EDITED)

        /** Without these there is no mural, so a repair never drops them. */
        private val ESSENTIAL_KEYS = setOf("id", "name", "design", "layers")

        /** Guest work a host snapshot would not bring back. */
        private val GUEST_WORK_KEYS = listOf(
            "doodle", "doodleImageUris", "evolutionImageUris", "cleanWallUri", "backgroundImageUri",
            "arCoreCaptureImageUri", "paintMarks", "paintGrid", "sphereSlamReferenceUri",
            "sphereSlamPaintMarks", "sphereSlamPaintGrid", "stepPlan",
        )

        /**
         * Prefixes of the images the editor writes under a new name on every replacement: the design
         * (import and co-op pixel replacement) and the wall photo.
         */
        private val SUPERSEDABLE_PREFIXES = listOf("design_", "bg_")

        /** Under filesDir, outside projects/: where a spectator archive is built before swap-in. */
        private const val SPECTATOR_STAGING_DIR = "coop_staging"
        /** Filename shape of [saveHybridKpmPage] output; [deleteHybridKpmPage] refuses anything else. */
        private const val HYBRID_KPM_PAGE_PREFIX = "hybrid_kpm_page_"
        private const val HYBRID_KPM_PAGE_SUFFIX = ".y8.gz"
        /** Generous ceiling (4096²) over the 1024-px capture cap, so a bad manifest cannot OOM. */
        private const val MAX_HYBRID_KPM_PAGE_BYTES = 4096 * 4096
        /**
         * Cap on total decompressed bytes accepted from an imported `.gxr` file. The file is
         * untrusted, so a zip bomb must not be able to fill the app sandbox. Entries stream to disk
         * and [hasRoomToImport] checks the free space up front, so this only has to sit above any
         * real project: up to [MAX_TARGET_IMAGES] target PNGs at ~5-15 MB each (up to ~450 MB) plus
         * design, evolution and SphereSLAM pages. [exportProjectToUri] refuses to write an archive
         * over it, so an export that reports success can be imported.
         */
        private const val MAX_IMPORT_BYTES = 2L * 1024 * 1024 * 1024

        /** The same cap for a co-op snapshot, which both peers hold in memory as one zip. */
        private const val MAX_SPECTATOR_BYTES = 512L * 1024 * 1024

        /** `project.json` is read into the heap whole, unlike every other entry. */
        private const val MAX_MANIFEST_BYTES = 128L * 1024 * 1024

        /** Each extracted entry becomes a file; a real project has well under a few hundred. */
        private const val MAX_ARCHIVE_ENTRIES = 10_000

        /**
         * Free space always required before an import starts extracting, on top of a multiple of the
         * archive's declared size: the manifest rewrite, directory entries and filesystem slack.
         */
        private const val IMPORT_MIN_FREE_BYTES = 64L * 1024 * 1024

        /** Under filesDir, outside projects/: where an import is built before it becomes a project. */
        private const val IMPORT_STAGING_DIR = "import_staging"

        /** Name prefix of the temp files [streamEntryBounded] extracts into the cache dir. */
        private const val EXTRACT_TEMP_PREFIX = "gxr_"

        /**
         * Cap on how many captured target images a single project keeps, enforced by
         * [pruneDoodleImages]. Nothing previously pruned this list, so repeated re-captures could grow
         * it, and its on-disk PNGs, without bound short of deleting the whole project. No existing
         * precedent in this codebase for the right number, so 30 is chosen as generous headroom for a
         * real capture session while still bounding worst-case storage to a few dozen PNGs.
         *
         * Note: the live capture flow appends via [appendDoodleImage], which does its own pruning and
         * never routes through [saveProject]'s `doodleImages` parameter — this cap/path is exercised by
         * tests and direct API use, not production captures.
         */
        private const val MAX_TARGET_IMAGES = 30
    }

    /**
     * The manifest in [file]. When it does not decode as written, the optional fields that fail are
     * dropped (list elements one by one) so one bad tracking value cannot lock the whole mural; the
     * original is set aside first. Failing that, the previous manifest is used. Throws when neither
     * can be read.
     */
    private fun readManifest(file: File): GraffitiProject {
        val text = file.readText()
        val failure = try {
            return json.decodeFromString<GraffitiProject>(text)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            e
        }
        val recovered = runCatching { repairManifest(text) }.getOrNull()
            ?: runCatching {
                json.decodeFromString<GraffitiProject>(File(file.parentFile, MANIFEST_BACKUP).readText())
            }.getOrNull()
            ?: throw failure
        Log.w("ProjectManager", "Recovered an unreadable manifest in ${file.parentFile?.name}", failure)
        val original = File(file.parentFile, MANIFEST_DAMAGED)
        if (!original.exists()) file.copyTo(original)
        return recovered
    }

    private fun repairManifest(text: String): GraffitiProject {
        val manifest = json.parseToJsonElement(text) as JsonObject
        val id = manifest.getValue("id")
        fun fits(key: String, value: JsonElement) = runCatching {
            json.decodeFromJsonElement<GraffitiProject>(JsonObject(mapOf("id" to id, key to value)))
        }.isSuccess
        val kept = manifest.mapNotNull { (key, value) ->
            if (key in ESSENTIAL_KEYS || fits(key, value)) return@mapNotNull key to value
            val elements = (value as? JsonArray)
                ?.let { list -> JsonArray(list.filter { fits(key, JsonArray(listOf(it))) }) }
            elements?.takeIf { fits(key, it) }?.let { key to it }
        }.toMap()
        return json.decodeFromJsonElement<GraffitiProject>(JsonObject(kept))
    }

    fun getProjectList(context: Context): List<String> {
        sweepInterruptedWork(context)
        val projectsDir = File(context.filesDir, "projects")
        if (!projectsDir.exists()) return emptyList()
        return projectsDir.listFiles()?.filter { it.isDirectory }?.map { it.name } ?: emptyList()
    }

    /**
     * A process killed mid-import or mid-join never reaches its cleanup. Once per process, removes
     * staging folders and extraction temp files left over from an earlier one; anything written since
     * this instance was created may belong to an import in flight and is left alone.
     */
    private fun sweepInterruptedWork(context: Context) {
        if (!staleWorkSwept.compareAndSet(false, true)) return
        val staging = listOf(IMPORT_STAGING_DIR, SPECTATOR_STAGING_DIR)
            .flatMap { File(context.filesDir, it).listFiles()?.asList().orEmpty() }
        val temps = context.cacheDir.listFiles { f -> f.name.startsWith(EXTRACT_TEMP_PREFIX) }?.asList().orEmpty()
        (staging + temps).filter { it.lastModified() < createdAtMs }.forEach { it.deleteRecursively() }
    }

    /** Throws [java.io.IOException] when any part of the project folder could not be deleted. */
    fun deleteProject(context: Context, projectName: String) {
        require(isSafeProjectId(projectName)) { "Unsafe project id" }
        val projectDir = File(context.filesDir, "projects/$projectName")
        synchronized(fileLock) {
            if (projectDir.exists() && !projectDir.deleteRecursively()) {
                throw java.io.IOException("Could not delete all of project $projectName")
            }
        }
    }

    suspend fun saveProject(
        context: Context,
        projectData: GraffitiProject,
        doodleImages: List<Bitmap>? = null,
        thumbnail: Bitmap? = null,
    ): GraffitiProject = saveProjectInternal(
        context = context,
        projectData = projectData,
        doodleImages = doodleImages,
        thumbnail = thumbnail,
        preserveExistingCaptureState = true,
    )

    /**
     * Persist an authoritative read-modify-write snapshot exactly as supplied.
     *
     * [saveProject] intentionally preserves capture/target fields when an older whole-object writer
     * omits them. That legacy safety net must NOT run for ProjectRepository's mutex-serialized
     * transform updates: null can be an explicit state transition (for example, clearing a missing
     * SphereSLAM reference), and resurrecting the old on-disk value makes memory and project.json
     * disagree. The repository uses this exact path only after transforming its current state under
     * the save mutex.
     */
    suspend fun saveProjectExact(
        context: Context,
        projectData: GraffitiProject,
    ): GraffitiProject = saveProjectInternal(
        context = context,
        projectData = projectData,
        doodleImages = null,
        thumbnail = null,
        preserveExistingCaptureState = false,
    )

    private suspend fun saveProjectInternal(
        context: Context,
        projectData: GraffitiProject,
        doodleImages: List<Bitmap>?,
        thumbnail: Bitmap?,
        preserveExistingCaptureState: Boolean,
    ): GraffitiProject = withContext(Dispatchers.IO) {
        synchronized(fileLock) {
            saveProjectLocked(context, projectData, doodleImages, thumbnail, preserveExistingCaptureState)
        }
    }

    private fun saveProjectLocked(
        context: Context,
        projectData: GraffitiProject,
        doodleImages: List<Bitmap>?,
        thumbnail: Bitmap?,
        preserveExistingCaptureState: Boolean,
    ): GraffitiProject {
        require(isSafeProjectId(projectData.id)) { "Unsafe project id" }
        // A damaged placeholder carries none of the project: writing it would replace what is left.
        if (projectData.isDamaged) throw java.io.IOException("Refusing to save damaged project ${projectData.id}")
        val root = File(context.filesDir, "projects/${projectData.id}")
        if (!root.exists()) root.mkdirs()

        // The target doodle must survive EVERY routine save (layer edits, autosave, re-entering
        // AR, etc.) and change only when the user creates a NEW target — which is the one path that
        // passes a non-null doodle. So when the incoming project carries no doodle, carry
        // over whatever is already persisted instead of nulling it. This makes it impossible for any
        // other writer (or a stale-snapshot race) to wipe the saved target — the view matrix and
        // capture rotation are captured alongside the doodle itself, so they follow the same
        // unconditional preserve-from-existing as the doodle/intrinsics/anchor; the wall feature
        // map and cloud anchor id can each legitimately be set on a routine (non-doodle) save
        // (e.g. the passive wall-map save), so those instead only fall back to the on-disk value when
        // the incoming project doesn't set one, same as the legacy target-doodle references (the
        // learned wall normal and the capture environment follow the same fallback).
        //
        // An incoming doodle does not switch the merge off wholesale. Only a doodle that
        // DIFFERS from the persisted one is a new target, and only the state expressed in the old
        // target's frame (the capture group, legacy refs, wall map, paint marks/grid, cloud anchor,
        // AR placement width) is taken verbatim from it. A stale writer that merely carries the
        // already-saved doodle gets the full merge, and the frame-independent state below
        // (SphereSLAM's own page group, the measured wall width) is preserved either way.
        val mergedCapture = if (preserveExistingCaptureState) {
            val f = File(root, "project.json")
            val existing = if (!f.exists()) null else try {
                readManifest(f)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // never swallow cancellation
            } catch (e: Exception) {
                // The saved target can't be read, so it can't be preserved: overwriting would drop it
                // for good (a later decoder fix could still recover it). Refuse, as for damaged projects.
                throw java.io.IOException("Refusing to save ${projectData.id}: its project.json does not decode", e)
            }
            if (existing != null) {
                // Nor is the saved Doodle as it was before its background close-ups were added to it:
                // a writer still holding that one must not put it back.
                val replacesDoodle = projectData.doodle?.let { incoming ->
                    incoming != existing.doodle && existing.doodle?.let(incoming::isExtendedBy) != true
                } ?: false
                val withTarget = if (replacesDoodle) projectData else projectData.copy(
                    doodle = existing.doodle,
                    doodleIntrinsics = existing.doodleIntrinsics,
                    doodleAnchor = existing.doodleAnchor,
                    doodleViewMatrix = existing.doodleViewMatrix,
                    doodleCaptureRotationDeg = existing.doodleCaptureRotationDeg,
                    arCoreCaptureImageUri = existing.arCoreCaptureImageUri,
                    // Learned by MobileGS at trusted locks (so a routine save may carry a newer one);
                    // an older whole-object writer that never saw it must not clear it.
                    doodleWallNormalEnu =
                        projectData.doodleWallNormalEnu.ifEmpty { existing.doodleWallNormalEnu },
                    doodleEarthFrame = projectData.doodleEarthFrame.ifEmpty { existing.doodleEarthFrame },
                    // Captured with the doodle, in the same frame as the view matrix above.
                    captureEnvironment = projectData.captureEnvironment ?: existing.captureEnvironment,
                    // Preserve the legacy target-doodle references too, so no save without them
                    // can wipe an existing target.
                    doodleData = projectData.doodleData ?: existing.doodleData,
                    doodleDataPath = projectData.doodleDataPath ?: existing.doodleDataPath,
                    wallFeatureMap = projectData.wallFeatureMap ?: existing.wallFeatureMap,
                    paintMarks = projectData.paintMarks ?: existing.paintMarks,
                    paintGrid = projectData.paintGrid ?: existing.paintGrid,
                    grownDoodle = projectData.grownDoodle ?: existing.grownDoodle,
                    sphereSlamPaintMarks = projectData.sphereSlamPaintMarks ?: existing.sphereSlamPaintMarks,
                    sphereSlamPaintGrid = projectData.sphereSlamPaintGrid ?: existing.sphereSlamPaintGrid,
                    sphereSlamGrownDoodle = projectData.sphereSlamGrownDoodle ?: existing.sphereSlamGrownDoodle,
                    cloudAnchorId = projectData.cloudAnchorId ?: existing.cloudAnchorId,
                    // Written once by the AR placement; a stale snapshot must not reset it.
                    arDesignHalfWidthM = if (projectData.arDesignHalfWidthM > 0f) projectData.arDesignHalfWidthM
                        else existing.arDesignHalfWidthM,
                )
                withTarget.copy(
                    // Standalone SphereSLAM's canonical wall page is just as persistent as the
                    // doodle: routine/stale saves must not silently erase it.
                    sphereSlamReferenceUri =
                        projectData.sphereSlamReferenceUri ?: existing.sphereSlamReferenceUri,
                    sphereSlamReferenceWidthMeters =
                        if (projectData.sphereSlamReferenceUri != null)
                            projectData.sphereSlamReferenceWidthMeters
                        else existing.sphereSlamReferenceWidthMeters,
                    sphereSlamReferencePhysicallyMetric =
                        if (projectData.sphereSlamReferenceUri != null)
                            projectData.sphereSlamReferencePhysicallyMetric
                        else existing.sphereSlamReferencePhysicallyMetric,
                    sphereSlamAnchorGeneration =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamAnchorGeneration
                        } else {
                            existing.sphereSlamAnchorGeneration
                        },
                    sphereSlamAnchorFrameVersion =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamAnchorFrameVersion
                        } else {
                            existing.sphereSlamAnchorFrameVersion
                        },
                    sphereSlamPlacementAnchorGeneration =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamPlacementAnchorGeneration
                        } else {
                            existing.sphereSlamPlacementAnchorGeneration
                        },
                    sphereSlamModeAdjustment =
                        projectData.sphereSlamModeAdjustment ?: existing.sphereSlamModeAdjustment,
                    // A new canonical page defines a new standalone object frame. Preserve an old
                    // seed only while the canonical reference URI itself is unchanged.
                    sphereSlamFingerprint =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamFingerprint
                        } else {
                            projectData.sphereSlamFingerprint ?: existing.sphereSlamFingerprint
                        },
                    sphereSlamFingerprintFrameVersion =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamFingerprintFrameVersion
                        } else {
                            existing.sphereSlamFingerprintFrameVersion
                        },
                    sphereSlamMapFromFingerprint =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamMapFromFingerprint
                        } else if (projectData.sphereSlamMapFromFingerprint.size == 16) {
                            projectData.sphereSlamMapFromFingerprint
                        } else {
                            existing.sphereSlamMapFromFingerprint
                        },
                    // The standalone wide-wall map is expressed in the SAME centred page frame as
                    // sphereSlamFingerprint. A new canonical page must never inherit the old map.
                    sphereSlamWallFeatureMap =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamWallFeatureMap
                        } else {
                            projectData.sphereSlamWallFeatureMap ?: existing.sphereSlamWallFeatureMap
                        },
                    sphereSlamWallFeatureMapFrameVersion =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamWallFeatureMapFrameVersion
                        } else {
                            existing.sphereSlamWallFeatureMapFrameVersion
                        },
                    sphereSlamAtlasPages =
                        if (
                            projectData.sphereSlamReferenceUri != null &&
                            projectData.sphereSlamReferenceUri != existing.sphereSlamReferenceUri
                        ) {
                            projectData.sphereSlamAtlasPages
                        } else if (projectData.sphereSlamAtlasPages.isNotEmpty()) {
                            projectData.sphereSlamAtlasPages
                        } else {
                            existing.sphereSlamAtlasPages
                        },
                    // Artist-measured; a stale whole-object writer must not erase it. A deliberate
                    // clear goes through updateProject (saveProjectExact), which bypasses this merge.
                    wallWidthMeters = projectData.wallWidthMeters ?: existing.wallWidthMeters,
                    // Same rule: a stale whole-object writer must not erase the artist's outline.
                    surfaceOutline = projectData.surfaceOutline.ifEmpty { existing.surfaceOutline },
                    // Belongs to the outline above; a writer that never saw it must not clear it. A deliberate
                    // clear (outline deleted or redrawn without a compass) goes through updateProject.
                    surfaceOutlineEarthFrame =
                        projectData.surfaceOutlineEarthFrame.ifEmpty { existing.surfaceOutlineEarthFrame },
                    // The cloud anchor is the outline's too, and its three fields travel together: the id, when it
                    // was hosted and its lifetime come from the same writer. A stale writer that never saw one
                    // keeps the stored triple; a deliberate clear goes through updateProject.
                    surfaceOutlineCloudAnchorId =
                        projectData.surfaceOutlineCloudAnchorId ?: existing.surfaceOutlineCloudAnchorId,
                    surfaceOutlineCloudHostedAtMillis =
                        if (projectData.surfaceOutlineCloudAnchorId != null) projectData.surfaceOutlineCloudHostedAtMillis
                        else existing.surfaceOutlineCloudHostedAtMillis,
                    surfaceOutlineCloudTtlDays =
                        if (projectData.surfaceOutlineCloudAnchorId != null) projectData.surfaceOutlineCloudTtlDays
                        else existing.surfaceOutlineCloudTtlDays,
                    // Learning progress is painting already done on the wall: a writer that never
                    // saw it must not erase it.
                    stepPlan = projectData.stepPlan ?: existing.stepPlan,
                )
            } else projectData
        } else projectData
        val incoming = preserveHybridKpmPage(root, mergedCapture, preserveExistingCaptureState)

        val thumbnailUri = if (thumbnail != null) {
            val file = File(root, "thumbnail.png")
            writePngAtomically(thumbnail, file, "project thumbnail")
            uriProvider.getUriForFile(file)
        } else {
            incoming.thumbnailUri ?: run {
                val file = File(root, "thumbnail.png")
                if (file.exists()) uriProvider.getUriForFile(file) else null
            }
        }

        // Properly append new targets to the existing list, then prune to MAX_TARGET_IMAGES so
        // repeated captures can't grow this list (and its on-disk PNGs) without bound. Filenames are
        // unique (not size-indexed): once the list is pruned to the cap its size stops growing, so an
        // index derived from it would collide with — and silently overwrite — a still-kept file.
        val savedDoodleUris = if (doodleImages != null) {
            val newUris = doodleImages.map { bitmap ->
                val file = File(root, "target_${UUID.randomUUID()}.png")
                writePngAtomically(bitmap, file, "target image")
                uriProvider.getUriForFile(file)
            }
            pruneDoodleImages(incoming.doodleImageUris + newUris, root, keep = incoming.arCoreCaptureImageUri)
        } else {
            incoming.doodleImageUris
        }

        val updatedGraffitiProject = incoming.copy(
            thumbnailUri = thumbnailUri,
            doodleImageUris = savedDoodleUris,
            lastModified = System.currentTimeMillis()
        )

        val jsonString = json.encodeToString(updatedGraffitiProject)
        val manifest = File(root, "project.json")
        // Best-effort: keeping the previous manifest must never be what stops a save.
        if (manifest.exists()) {
            runCatching { manifest.copyTo(File(root, MANIFEST_BACKUP), overwrite = true) }
        }
        atomicWriteText(manifest, jsonString)
        // Return what was actually persisted (after preserve-merges) so callers publish that.
        return updatedGraffitiProject
    }

    /**
     * Writes [text] to [target] atomically: stream into a sibling temp file then rename
     * over the target, so a crash/kill/IO-error mid-write can never leave a truncated
     * project.json that would fail to parse and silently drop the project on next load.
     * Throws rather than silently falling back to a non-atomic direct write if the rename
     * can't be made to succeed.
     */
    private fun atomicWriteText(target: File, text: String) {
        val tmp = File.createTempFile("${target.name}.", ".tmp", target.parentFile)
        try {
            // Flushed to the device before the rename, like the other writers here: without the sync a
            // power loss after the rename can still leave an empty or partial project.json.
            java.io.FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray())
                out.flush()
                out.fd.sync()
            }
            // Some filesystems won't rename onto an existing file on the first try; retry a
            // couple times before giving up, rather than falling back to a direct write onto
            // target, which a crash mid-write could leave truncated.
            var renamed = tmp.renameTo(target)
            var attempt = 0
            while (!renamed && attempt < 2) {
                attempt++
                renamed = tmp.renameTo(target)
            }
            check(renamed) { "Could not atomically replace ${target.name}" }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /**
     * Encodes [bitmap] as PNG into a sibling temp file, fsyncs it, then renames it over [target], the
     * same commit discipline as [saveSphereSlamReference]. A failed encode (compress returns false),
     * a full disk or a kill mid-write therefore never leaves a truncated PNG at [target]; it throws
     * instead, so no caller records a URI for an image that was not fully written.
     */
    private fun writePngAtomically(bitmap: Bitmap, target: File, label: String) {
        val tmp = File.createTempFile("${target.nameWithoutExtension}_", ".tmp", target.parentFile)
        try {
            FileOutputStream(tmp).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Could not encode $label" }
                out.flush()
                out.fd.sync()
            }
            check(tmp.renameTo(target)) { "Could not install $label" }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /**
     * Drops the oldest entries once [uris] exceeds [MAX_TARGET_IMAGES], deleting their backing files
     * so a pruned entry doesn't leak a PNG that nothing references any more.
     */
    private fun pruneDoodleImages(uris: List<Uri>, root: File, keep: Uri? = null): List<Uri> {
        val kept = keepNewest(uris, keep)
        if (kept.size == uris.size) return uris
        val canonicalRoot = root.canonicalFile
        (uris - kept.toSet()).forEach { uri ->
            try {
                val file = uri.path?.let { File(it).canonicalFile }
                if (
                    uri.scheme == "file" && file != null && file.parentFile == canonicalRoot &&
                    file.name.startsWith("target_") && file.extension == "png"
                ) file.delete()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort: a failed delete just leaves an orphaned file, not a correctness issue.
            }
        }
        return kept
    }

    /** The newest [MAX_TARGET_IMAGES] of [uris], oldest first, never dropping [keep]. */
    private fun keepNewest(uris: List<Uri>, keep: Uri?): List<Uri> {
        if (uris.size <= MAX_TARGET_IMAGES) return uris
        val held = keep?.takeIf { it in uris }
        val rest = uris.filter { it != held }.takeLast(if (held != null) MAX_TARGET_IMAGES - 1 else MAX_TARGET_IMAGES)
        return if (held == null) rest else uris.filter { it == held || it in rest }
    }

    /**
     * Writes a new rectified wall page for standalone SphereSLAM and returns its URI.
     *
     * Each successful write gets a unique final filename. The caller commits that URI together with
     * its scale metadata through ProjectRepository.updateProject(), then deletes the previously
     * referenced file. Versioning is intentional: overwriting a single canonical PNG before
     * project.json commits can leave new pixels paired with old scale metadata after process death.
     */
    suspend fun saveSphereSlamReference(
        context: Context,
        projectId: String,
        bitmap: Bitmap,
    ): Uri = withContext(Dispatchers.IO) {
        require(isSafeProjectId(projectId)) { "Unsafe project id" }
        val root = File(context.filesDir, "projects/$projectId").also { if (!it.exists()) it.mkdirs() }
        val target = File(root, "sphereslam_reference_${UUID.randomUUID()}.png")
        val tmp = File.createTempFile("sphereslam_reference_", ".tmp", root)
        try {
            FileOutputStream(tmp).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    "Could not encode SphereSLAM reference image"
                }
                out.flush()
                out.fd.sync()
            }
            check(tmp.renameTo(target)) { "Could not install SphereSLAM reference image" }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        uriProvider.getUriForFile(target)
    }

    /**
     * Best-effort deletion for a standalone SphereSLAM reference owned by [projectId].
     *
     * Accept the old fixed canonical filename for cleanup/migration as well as the current
     * versioned names, but never delete a path outside this project directory.
     */
    suspend fun deleteSphereSlamReference(
        context: Context,
        projectId: String,
        uri: Uri?,
    ) = withContext(Dispatchers.IO) {
        if (!isSafeProjectId(projectId)) return@withContext
        val path = uri?.path ?: return@withContext
        val root = File(context.filesDir, "projects/$projectId").canonicalFile
        val file = File(path).canonicalFile
        val validName =
            file.name == "sphereslam_reference.png" ||
                (file.name.startsWith("sphereslam_reference_") && file.extension == "png")
        if (file.parentFile == root && validName) {
            synchronized(fileLock) { runCatching { file.delete() } }
        }
    }

    /**
     * The hybrid KPM page's six fields are one unit keyed on its URI, written only by the hybrid
     * persist transform (saveProjectExact, which bypasses this). A stale whole-object writer that
     * carries no page must not erase it — with OR without a doodle in hand: a snapshot taken
     * after a target's doodle saved but before its page committed carries the doodle and
     * would skip the doodle-null merge above. Keeping an older page is safe: it restores only
     * while the project's doodle matches its key.
     */
    private fun preserveHybridKpmPage(
        root: File,
        project: GraffitiProject,
        preserve: Boolean,
    ): GraffitiProject {
        if (!preserve || project.hybridKpmPageUri != null) return project
        val existing = try {
            val f = File(root, "project.json")
            if (f.exists()) readManifest(f) else null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return project
        if (existing.hybridKpmPageUri == null) return project
        return project.copy(
            hybridKpmPageUri = existing.hybridKpmPageUri,
            hybridKpmPageWidthPx = existing.hybridKpmPageWidthPx,
            hybridKpmPageHeightPx = existing.hybridKpmPageHeightPx,
            hybridKpmPageWidthMeters = existing.hybridKpmPageWidthMeters,
            hybridKpmPageFromArtwork = existing.hybridKpmPageFromArtwork,
            hybridKpmDoodleKey = existing.hybridKpmDoodleKey,
        )
    }

    /**
     * Writes the hybrid (ARCore-sidecar) KPM page as gzip'd raw 8-bit luma and returns its URI.
     *
     * Raw luma rather than PNG: the matcher consumes luma, and a grey ARGB bitmap round trip through
     * PNG and back through a luma formula is not guaranteed bit-exact. Versioned filename, temp file,
     * fsync, rename — the same commit discipline as [saveSphereSlamReference].
     */
    suspend fun saveHybridKpmPage(
        context: Context,
        projectId: String,
        luma: ByteArray,
    ): Uri = withContext(Dispatchers.IO) {
        require(luma.isNotEmpty())
        require(isSafeProjectId(projectId)) { "Unsafe project id" }
        val root = File(context.filesDir, "projects/$projectId").also { if (!it.exists()) it.mkdirs() }
        val target = File(root, "${HYBRID_KPM_PAGE_PREFIX}${UUID.randomUUID()}$HYBRID_KPM_PAGE_SUFFIX")
        val tmp = File.createTempFile(HYBRID_KPM_PAGE_PREFIX, ".tmp", root)
        try {
            FileOutputStream(tmp).use { out ->
                java.util.zip.GZIPOutputStream(out).let { gz ->
                    gz.write(luma)
                    gz.finish()
                }
                out.flush()
                out.fd.sync()
            }
            check(tmp.renameTo(target)) { "Could not install hybrid KPM page" }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        uriProvider.getUriForFile(target)
    }

    /**
     * Reads a page written by [saveHybridKpmPage]. Returns null — never a partial or padded buffer —
     * when the file is missing, unreadable, or does not hold exactly [expectedBytes] bytes.
     */
    suspend fun readHybridKpmPage(uri: Uri, expectedBytes: Int): ByteArray? = withContext(Dispatchers.IO) {
        // The size comes from project.json, which may be an imported or peer-sent manifest; refuse
        // anything a real page (≤ 1024 px per side at capture) could not be, before allocating.
        if (expectedBytes <= 0 || expectedBytes > MAX_HYBRID_KPM_PAGE_BYTES) return@withContext null
        val path = uri.path ?: return@withContext null
        runCatching {
            java.util.zip.GZIPInputStream(File(path).inputStream().buffered()).use { gz ->
                val out = ByteArray(expectedBytes)
                var read = 0
                while (read < expectedBytes) {
                    val n = gz.read(out, read, expectedBytes - read)
                    if (n < 0) return@use null
                    read += n
                }
                if (gz.read() != -1) null else out
            }
        }.getOrNull()
    }

    /** Best-effort deletion of a hybrid KPM page owned by [projectId]; never outside its directory. */
    suspend fun deleteHybridKpmPage(
        context: Context,
        projectId: String,
        uri: Uri?,
    ) = withContext(Dispatchers.IO) {
        if (!isSafeProjectId(projectId)) return@withContext
        val path = uri?.path ?: return@withContext
        val root = File(context.filesDir, "projects/$projectId").canonicalFile
        val file = File(path).canonicalFile
        val validName = file.name.startsWith(HYBRID_KPM_PAGE_PREFIX) && file.name.endsWith(HYBRID_KPM_PAGE_SUFFIX)
        if (file.parentFile == root && validName) synchronized(fileLock) { runCatching { file.delete() } }
    }

    /** Write one additional rectified KPM page without changing canonical page 0. */
    suspend fun saveSphereSlamAtlasPage(
        context: Context,
        projectId: String,
        pageNo: Int,
        bitmap: Bitmap,
    ): Uri = withContext(Dispatchers.IO) {
        require(pageNo > 0)
        require(isSafeProjectId(projectId)) { "Unsafe project id" }
        val root = File(context.filesDir, "projects/$projectId").also { if (!it.exists()) it.mkdirs() }
        val target = File(root, "sphereslam_page_${pageNo}_${UUID.randomUUID()}.png")
        val tmp = File.createTempFile("sphereslam_page_${pageNo}_", ".tmp", root)
        try {
            FileOutputStream(tmp).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    "Could not encode SphereSLAM atlas page"
                }
                out.flush()
                out.fd.sync()
            }
            check(tmp.renameTo(target)) { "Could not install SphereSLAM atlas page" }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        uriProvider.getUriForFile(target)
    }

    suspend fun deleteSphereSlamAtlasPage(
        context: Context,
        projectId: String,
        uri: Uri?,
    ) = withContext(Dispatchers.IO) {
        if (!isSafeProjectId(projectId)) return@withContext
        val path = uri?.path ?: return@withContext
        val root = File(context.filesDir, "projects/$projectId").canonicalFile
        val file = File(path).canonicalFile
        val validName = file.name.startsWith("sphereslam_page_") && file.extension == "png"
        if (file.parentFile == root && validName) synchronized(fileLock) { runCatching { file.delete() } }
    }

    /**
     * Writes [bitmap] to disk as the next target image for [projectId] and returns the resulting
     * (pruned) URI list — pure file IO, does NOT touch project.json. Callers own folding the result
     * into the project (e.g. via [ProjectRepository.updateProject]'s atomic transform) so this can be
     * used by writers that must not perform a whole-object [saveProject] (see MainViewModel's target
     * capture paths, which used to call [saveProject] directly and could silently clobber a concurrent
     * AR wall-map or editor design save).
     */
    suspend fun appendDoodleImage(
        context: Context,
        projectId: String,
        existingUris: List<Uri>,
        bitmap: Bitmap,
        keep: Uri? = null,
    ): List<Uri> = withContext(Dispatchers.IO) {
        require(isSafeProjectId(projectId)) { "Unsafe project id" }
        val root = File(context.filesDir, "projects/$projectId").also { if (!it.exists()) it.mkdirs() }
        // Unique filename, not size-indexed — see the comment in saveProject's target-image block for
        // why an index derived from (possibly already-pruned) list size would collide.
        val file = File(root, "target_${UUID.randomUUID()}.png")
        writePngAtomically(bitmap, file, "target image")
        // Only the LIST is pruned here: the dropped files are still referenced by project.json until the
        // caller commits this list, so the caller deletes them afterwards ([deleteDoodleImages]).
        // [keep] (the ARCore capture photo) survives the pruning.
        keepNewest(existingUris + uriProvider.getUriForFile(file), keep)
    }

    /**
     * Delete target-image files that the committed project no longer references (the entries
     * [appendDoodleImage] pruned), or a new one whose commit lost the race. Best-effort.
     */
    suspend fun deleteDoodleImages(uris: Collection<Uri>) = withContext(Dispatchers.IO) {
        val projectsRoot = File(appContext.filesDir, "projects").canonicalFile
        synchronized(fileLock) {
            uris.forEach { uri ->
                try {
                    val file = uri.path?.let { File(it).canonicalFile }
                    val projectDir = file?.parentFile
                    if (
                        uri.scheme == "file" && file != null && projectDir != null &&
                        projectDir.parentFile == projectsRoot && projectDir.isDirectory &&
                        file.name.startsWith("target_") && file.extension == "png"
                    ) file.delete()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed delete leaves an orphaned file, not a dangling reference.
                }
            }
        }
    }

    /**
     * Loads a project's metadata, applying [migrateInMemory] purely in memory.
     *
     * This used to be two functions: this read-only one (used everywhere — dashboard listing, repo
     * `getProject`/`loadProject`, `updateDoodleData`) plus a `loadProject(): LoadedProject?`
     * that additionally loaded every target-image bitmap and — its one distinguishing behavior —
     * persisted the migration back to project.json. That second function had no caller anywhere in
     * the codebase (nothing ever consumed a `LoadedProject`'s bitmaps either), so the "persist on
     * full load" behavior a couple of old comments described never actually happened: every real load
     * went through this function, which was always read-only. Migrations stay in-memory-only and are
     * re-applied (cheaply — a couple of reference/equality checks) on every load; the dead function
     * and its now-inaccurate comments have been removed rather than wired up, since nothing in the
     * app needs pre-loaded target-image bitmaps and re-migrating on every read is not a real cost.
     *
     * When the manifest's id does not match [projectId], the folder name, the manifest is repaired
     * (re-keyed to the folder name and rewritten atomically, logged) if the folder name is a valid
     * project id; otherwise this returns null and logs.
     */
    suspend fun loadProjectMetadata(context: Context, projectId: String): GraffitiProject? = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "projects/$projectId")
        val projectFile = File(root, "project.json")
        if (!projectFile.exists()) return@withContext null

        return@withContext try {
            val jsonString = projectFile.readText()
            val project = readManifest(projectFile)
            // The folder name is the project's identity everywhere else (saves, deletes, the file
            // URIs under it). A manifest whose id differs (a legacy half-finished import that kept
            // the archive's id, a hand-copied folder) would list under one id and then save, delete
            // and open under another. Refusing it would orphan the folder - listed nowhere it can be
            // opened, undeletable from the app, its files leaking - so when the folder name is itself
            // a valid project id the manifest is REPAIRED: re-keyed to the folder and written back
            // atomically. Only a folder whose name cannot be a project id is refused.
            if (project.id != projectId) {
                if (!isSafeProjectId(projectId)) {
                    Log.e(
                        "ProjectManager",
                        "Refusing project folder '$projectId': its manifest id is '${project.id}' " +
                            "and the folder name is not a valid project id",
                    )
                    return@withContext null
                }
                val repaired = rekeyProject(project, projectId)
                Log.w(
                    "ProjectManager",
                    "Repairing project folder '$projectId': manifest id '${project.id}' re-keyed to the folder name",
                )
                try {
                    // Unchanged since it was read: a save that landed meanwhile must not be undone.
                    synchronized(fileLock) {
                        if (projectFile.readText() == jsonString) {
                            atomicWriteText(projectFile, json.encodeToString(repaired))
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The in-memory repair is still correct, and the next successful save writes it.
                    Log.e("ProjectManager", "Could not write back the repaired manifest of '$projectId'", e)
                }
                return@withContext migrateInMemory(repaired)
            }
            migrateInMemory(project)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // never swallow cancellation
        } catch (e: Exception) {
            Log.e("ProjectManager", "Failed to load project metadata", e)
            damagedPlaceholder(projectId, projectFile)
        }
    }

    /**
     * An unreadable project.json (a decode or validation failure) keeps the project in the library as
     * damaged instead of dropping it: its files stay intact, it can be deleted, and it is never opened
     * or written. The name is salvaged from the raw JSON when it can be.
     */
    private fun damagedPlaceholder(projectId: String, projectFile: File): GraffitiProject? {
        if (!isSafeProjectId(projectId)) return null
        val name = runCatching {
            (Json.parseToJsonElement(projectFile.readText()) as? kotlinx.serialization.json.JsonObject)
                ?.get("name")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: projectId
        return GraffitiProject(
            id = projectId,
            name = name,
            lastModified = projectFile.lastModified(),
            isDamaged = true,
        )
    }

    /**
     * [project] under a new id: the id itself, and every file reference that names the old id's
     * folder (`/projects/<old>/`) re-pointed at the new one's. References that do not mention the old
     * folder are left alone.
     */
    private fun rekeyProject(project: GraffitiProject, newId: String): GraffitiProject {
        val oldMarker = "/projects/${project.id}/"
        val newMarker = "/projects/$newId/"
        fun path(p: String): String = p.replace(oldMarker, newMarker)
        fun uri(u: Uri): Uri = u.toString().let { if (oldMarker in it) Uri.parse(path(it)) else u }
        fun uri(u: Uri?): Uri? = u?.let { uri(it) }
        return project.copy(
            id = newId,
            design = project.design?.let { layer ->
                layer.copy(
                    uri = uri(layer.uri),
                    originalUri = uri(layer.originalUri),
                    stencilSheets = layer.stencilSheets.map { sheet -> sheet.copy(uri = path(sheet.uri)) },
                )
            },
            layers = project.layers.map { it.copy(uri = uri(it.uri)) },
            backgroundImageUri = uri(project.backgroundImageUri),
            overlayImageUri = uri(project.overlayImageUri),
            originalOverlayImageUri = uri(project.originalOverlayImageUri),
            thumbnailUri = uri(project.thumbnailUri),
            doodleImageUris = project.doodleImageUris.map { uri(it) },
            cleanWallUri = uri(project.cleanWallUri),
            arCoreCaptureImageUri = uri(project.arCoreCaptureImageUri),
            sphereSlamReferenceUri = uri(project.sphereSlamReferenceUri),
            sphereSlamAtlasPages = project.sphereSlamAtlasPages.map { it.copy(referenceUri = uri(it.referenceUri)) },
            evolutionImageUris = project.evolutionImageUris.map { uri(it) },
            hybridKpmPageUri = uri(project.hybridKpmPageUri),
            doodleDataPath = project.doodleDataPath?.let { path(it) },
        )
    }

    /**
     * Brings an on-disk project up to the current shape, purely in memory. Returns [project] itself
     * (same reference) when nothing needed migrating, so callers can detect change by identity and
     * decide whether to persist.
     *
     * Two generations of migration now. The older one folds `legacyVisuals` (a single image's
     * transform and tone, from before layers existed) onto the image itself. The newer one collapses
     * the layer LIST back to one `design`, because multilayer editing moved to the companion design
     * app — the first layer wins, which is the one the artist was placing.
     */
    private fun migrateInMemory(project: GraffitiProject): GraffitiProject {
        val collapsed = when {
            project.design != null -> project
            project.layers.isNotEmpty() -> project.copy(design = project.layers.first(), layers = emptyList())
            else -> project
        }
        val migrated = migrateLegacyVisuals(collapsed)
        return if (migrated === collapsed && collapsed === project) project else migrated
    }

    private fun migrateLegacyVisuals(project: GraffitiProject): GraffitiProject {
        val lv = project.legacyVisuals
        val defaults = LegacyVisuals()
        if (lv == defaults) return project

        val migratedDesign: OverlayLayer? = when {
            project.design == null && project.overlayImageUri != null -> {
                val uri = project.overlayImageUri!!
                    OverlayLayer(
                        uri = uri,
                        name = "Overlay",
                        scale = lv.scale,
                        offset = lv.offset,
                        rotationX = lv.rotationX,
                        rotationY = lv.rotationY,
                        rotationZ = lv.rotationZ,
                        opacity = lv.opacity,
                        blendMode = lv.blendMode.toModelBlendMode(),
                        brightness = lv.brightness,
                        contrast = lv.contrast,
                        saturation = lv.saturation,
                        colorBalanceR = lv.colorBalanceR,
                        colorBalanceG = lv.colorBalanceG,
                        colorBalanceB = lv.colorBalanceB
                    )
            }
            project.design?.hasDefaultVisuals() == true -> {
                project.design!!.copy(
                    scale = lv.scale,
                    offset = lv.offset,
                    rotationX = lv.rotationX,
                    rotationY = lv.rotationY,
                    rotationZ = lv.rotationZ,
                    opacity = lv.opacity,
                    blendMode = lv.blendMode.toModelBlendMode(),
                    brightness = lv.brightness,
                    contrast = lv.contrast,
                    saturation = lv.saturation,
                    colorBalanceR = lv.colorBalanceR,
                    colorBalanceG = lv.colorBalanceG,
                    colorBalanceB = lv.colorBalanceB
                )
            }
            else -> project.design
        }

        return project.copy(design = migratedDesign, legacyVisuals = defaults)
    }

    private fun OverlayLayer.hasDefaultVisuals(): Boolean {
        return scale == 1f && offset == Offset.Zero && rotationX == 0f && rotationY == 0f && rotationZ == 0f &&
                opacity == 1f && blendMode == ModelBlendMode.SrcOver && brightness == 0f && contrast == 1f &&
                saturation == 1f && colorBalanceR == 1f && colorBalanceG == 1f && colorBalanceB == 1f
    }

    /**
     * Zips the project folder into [uri]. Returns true only when the whole archive was written: a
     * failure mid-write still closes the zip (leaving a readable but incomplete archive), so callers
     * must not share [uri]'s contents unless this returns true. Returns false, writing nothing, for a
     * project [importProjectFromUri] would refuse: a missing required file, or over the import limits.
     */
    fun exportProjectToUri(context: Context, projectId: String, uri: Uri): Boolean {
        if (!isSafeProjectId(projectId)) return false
        val sourceFolder = File(context.filesDir, "projects/$projectId")
        if (!sourceFolder.exists()) return false

        return try {
            synchronized(fileLock) {
                // Where the wall is stays on this device: a shared .gxr carries project.json with
                // every location removed, exactly as Link does (serializeCurrentProject).
                val manifest = File(sourceFolder, "project.json")
                val project = readManifest(manifest)
                val stripped = json.encodeToString(withoutLocation(project)).toByteArray(Charsets.UTF_8)
                // Throws for a missing required asset, which import would refuse.
                relocateProjectFiles(project, sourceFolder)
                check(fitsArchiveLimits(sourceFolder, stripped.size.toLong(), MAX_IMPORT_BYTES)) {
                    "Project is too large to be imported again"
                }
                val os = context.contentResolver.openOutputStream(uri) ?: return false
                os.use { writeArchive(sourceFolder, stripped, it) }
            }
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("ProjectManager", "Export failed", e)
            false
        }
    }

    /**
     * Zips the files of a project that cannot be read into [uri], so the artist can get the images
     * out. Not an importable .gxr. The manifest goes in only if it parses, with location removed.
     */
    fun exportDamagedProjectToUri(context: Context, projectId: String, uri: Uri): Boolean {
        val folder = File(context.filesDir, "projects/$projectId")
        if (!isSafeProjectId(projectId) || !folder.isDirectory) return false
        return try {
            synchronized(fileLock) {
                val manifest = runCatching {
                    val raw = json.parseToJsonElement(File(folder, "project.json").readText()) as JsonObject
                    val kept = raw - setOf("gpsData", "geoAnchor", "captureEnvironment", "calibrationSnapshots")
                    json.encodeToString(JsonElement.serializer(), JsonObject(kept)).toByteArray()
                }.getOrNull()
                val out = context.contentResolver.openOutputStream(uri) ?: return false
                ZipOutputStream(out).use { zos ->
                    val files = folder.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }
                    for (file in files) {
                        val name = file.relativeTo(folder).invariantSeparatorsPath
                        if (name in LOCAL_ONLY_FILES || name.startsWith(PENDING_WORK_PREFIX)) continue
                        zos.putNextEntry(ZipEntry(name))
                        FileInputStream(file).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                    if (manifest != null) {
                        zos.putNextEntry(ZipEntry("project.json"))
                        zos.write(manifest)
                        zos.closeEntry()
                    }
                }
            }
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e("ProjectManager", "Saving a damaged project's files failed", e)
            false
        }
    }

    /** The files of [folder] that belong in an archive, keyed by entry name; no manifest. */
    private fun archiveFiles(folder: File): List<Pair<String, File>> {
        val superseded = unreferencedImageFiles(folder) + LOCAL_ONLY_FILES
        return folder.walkTopDown()
            // A temp file left by an interrupted write is never project content, and a leftover
            // manifest temp still holds the capture location.
            .filter { it.isFile && !it.name.endsWith(".tmp") }
            .map { it.relativeTo(folder).invariantSeparatorsPath to it }
            .filter { (name, _) -> name !in superseded && !name.startsWith(PENDING_WORK_PREFIX) }
            .toList()
    }

    private fun fitsArchiveLimits(folder: File, manifestBytes: Long, maxBytes: Long): Boolean {
        val files = archiveFiles(folder)
        return manifestBytes <= MAX_MANIFEST_BYTES &&
            files.size < MAX_ARCHIVE_ENTRIES &&
            manifestBytes + files.sumOf { it.second.length() } <= maxBytes
    }

    private fun writeArchive(folder: File, manifest: ByteArray, out: java.io.OutputStream) {
        ZipOutputStream(out).use { zos ->
            for ((name, file) in archiveFiles(folder)) {
                zos.putNextEntry(ZipEntry(name))
                FileInputStream(file).use { it.copyTo(zos) }
                zos.closeEntry()
            }
            zos.putNextEntry(ZipEntry("project.json"))
            zos.write(manifest)
            zos.closeEntry()
        }
    }

    /**
     * Streams the current ZIP entry straight to a fresh temp file under [cacheDir], bounding the
     * CUMULATIVE decompressed size: aborts (deletes the temp file, returns null) the moment
     * [runningTotal] + this entry would exceed [maxBytes].
     *
     * Writing to disk as we go — rather than buffering the whole entry in memory first and checking
     * the cap afterwards — is what makes the cap actually protective: a heap `ByteArrayOutputStream`
     * doubles its backing array as it grows, so a single entry a few hundred MB under the cap could
     * OOM a typical Android heap long before this function's own size check ever ran. The chunk size
     * (64 KiB) bounds how much of any one entry is ever in memory at once, regardless of the entry's
     * total (possibly cap-sized) length.
     *
     * Returns (tempFile, newRunningTotal), or null once the cap is exceeded.
     */
    private fun streamEntryBounded(
        zis: ZipInputStream,
        runningTotal: Long,
        cacheDir: File,
        maxBytes: Long,
    ): Pair<File, Long>? {
        val tmp = File.createTempFile(EXTRACT_TEMP_PREFIX, null, cacheDir)
        val chunk = ByteArray(64 * 1024)
        var total = runningTotal
        var exceeded = false
        FileOutputStream(tmp).use { out ->
            while (true) {
                val n = zis.read(chunk)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    exceeded = true
                    break
                }
                out.write(chunk, 0, n)
            }
        }
        if (exceeded) {
            tmp.delete()
            return null
        }
        return tmp to total
    }

    /**
     * Whether the device has the free space to extract an archive that EXPANDS to [expandedBytes]
     * (see [expandedArchiveSize]; negative when it could not be determined).
     *
     * Sized from the uncompressed bytes, not the archive's length: a few KB of highly compressible
     * data inflates to hundreds of MB, and a check against the compressed length used to pass it.
     *
     * Extraction first streams every entry to a temp file under the cache dir (at most
     * [MAX_IMPORT_BYTES] in total) and then moves or, across filesystems, copies it into staging, so
     * the worst case holds the data twice. The requirement is [IMPORT_MIN_FREE_BYTES] plus twice the
     * expanded size, never more than twice [MAX_IMPORT_BYTES]. An archive that expands past
     * [MAX_IMPORT_BYTES] is refused outright (the cumulative cap would abort it part-way anyway).
     * With an unknown size only the floor applies; the cap in [streamEntryBounded] still bounds the
     * rest, and a disk that fills mid-way fails the import cleanly.
     *
     * [freeBytes] is the smaller of the cache and files dirs' usable space unless a test supplies one.
     */
    internal fun hasRoomToImport(
        expandedBytes: Long,
        freeBytes: Long = minOf(appContext.cacheDir.usableSpace, appContext.filesDir.usableSpace),
    ): Boolean {
        if (expandedBytes > MAX_IMPORT_BYTES) return false
        val needed = if (expandedBytes > 0) {
            minOf(IMPORT_MIN_FREE_BYTES + 2 * expandedBytes, 2 * MAX_IMPORT_BYTES)
        } else {
            IMPORT_MIN_FREE_BYTES
        }
        return freeBytes >= needed
    }

    /**
     * Total uncompressed size of the archive behind [uri], or -1 when it cannot be read.
     *
     * Counts the bytes each entry actually inflates to rather than trusting the entries' declared
     * sizes: those are attacker-controlled, and absent (-1) for archives written as a stream. Reading
     * stops once the total passes [MAX_IMPORT_BYTES], so a decompression bomb costs a bounded amount
     * of work here and the returned value (> the cap) is enough for [hasRoomToImport] to refuse it.
     */
    private fun expandedArchiveSize(uri: Uri): Long = try {
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zis ->
                val sink = ByteArray(64 * 1024)
                var total = 0L
                var entry = zis.nextEntry
                while (entry != null && total <= MAX_IMPORT_BYTES) {
                    if (!entry.isDirectory) {
                        while (total <= MAX_IMPORT_BYTES) {
                            val n = zis.read(sink)
                            if (n < 0) break
                            total += n
                        }
                    }
                    entry = if (total > MAX_IMPORT_BYTES) null else zis.nextEntry
                }
                total
            }
        } ?: -1L
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        -1L
    }

    suspend fun importProjectFromUri(context: Context, uri: Uri): GraffitiProject? = withContext(Dispatchers.IO) {
        // All callers pass the application context here (same object as the injected [appContext]),
        // so the body uses [appContext] throughout rather than mixing it with this parameter.
        val extractedFiles = mutableMapOf<String, File>()
        var stagingDir: File? = null
        return@withContext try {
            if (!hasRoomToImport(expandedArchiveSize(uri))) {
                Log.e("ProjectManager", "Import refused: not enough free storage to extract the archive")
                return@withContext null
            }
            appContext.contentResolver.openInputStream(uri)?.use { inputStream ->
                ZipInputStream(inputStream).use { zis ->
                    var projectData: GraffitiProject? = null
                    var totalBytes = 0L

                    var entries = 0
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (++entries > MAX_ARCHIVE_ENTRIES) {
                            Log.e("ProjectManager", "Import aborted: more than $MAX_ARCHIVE_ENTRIES entries")
                            return@use null
                        }
                        val name = entry.name
                        val relativeName = if (name.contains('/')) name.substringAfter('/') else name

                        if (!entry.isDirectory && relativeName.isNotEmpty()) {
                            val streamed =
                                streamEntryBounded(zis, totalBytes, appContext.cacheDir, MAX_IMPORT_BYTES)
                            if (streamed == null) {
                                Log.e("ProjectManager", "Import aborted: archive exceeds $MAX_IMPORT_BYTES bytes")
                                return@use null
                            }
                            val (tmpFile, newTotal) = streamed
                            totalBytes = newTotal
                            if (relativeName == "project.json") {
                                if (tmpFile.length() > MAX_MANIFEST_BYTES) {
                                    Log.e("ProjectManager", "Import aborted: project.json is too large")
                                    tmpFile.delete()
                                    return@use null
                                }
                                try {
                                    projectData = json.decodeFromString<GraffitiProject>(tmpFile.readText())
                                } catch (e: Exception) {
                                    Log.e("ProjectManager", "Failed to parse project.json", e)
                                }
                            }
                            // Duplicate entry names (e.g. two entries whose first path segment strips
                            // to the same relative name) must not leak the SUPERSEDED temp file — the
                            // map assignment below would otherwise drop the only reference to it.
                            extractedFiles.remove(relativeName)?.delete()
                            extractedFiles[relativeName] = tmpFile
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }

                    val project = projectData ?: return@use null
                    // project.id comes from the (untrusted) archive and becomes a path segment.
                    if (!isSafeProjectId(project.id)) {
                        Log.e("ProjectManager", "Import rejected: unsafe project id")
                        return@use null
                    }
                    // An import is a new library entry when this id already exists. Never
                    // overwrite a working mural with an older shared/archive copy.
                    val importedId = if (File(appContext.filesDir, "projects/${project.id}").exists())
                        java.util.UUID.randomUUID().toString() else project.id
                    val destDir = File(appContext.filesDir, "projects/$importedId")
                    // Built outside projects/ (like loadAsSpectator), so the archive's project.json,
                    // which still carries the sender's id, is never visible as a library entry, and
                    // a failure or kill part-way leaves nothing listed. The folder only appears under
                    // its final name, whole, once the corrected manifest has been written.
                    val staging = File(appContext.filesDir, "$IMPORT_STAGING_DIR/${UUID.randomUUID()}")
                        .also { it.mkdirs() }
                    stagingDir = staging
                    check(staging.isDirectory) { "Could not create import staging directory" }

                    for ((name, tmpFile) in extractedFiles) {
                        val dest = resolveInside(staging, name) ?: continue
                        dest.parentFile?.mkdirs()
                        if (dest.exists()) dest.delete()
                        if (!tmpFile.renameTo(dest)) {
                            tmpFile.copyTo(dest, overwrite = true)
                            tmpFile.delete()
                        }
                    }
                    // Validate and re-key against the staged files, but point every URI at the final
                    // folder the staging directory is about to become.
                    val imported = relocateProjectFiles(project, staging, finalRoot = destDir)
                        .copy(id = importedId)
                    atomicWriteText(File(staging, "project.json"), json.encodeToString(imported))
                    destDir.parentFile?.mkdirs()
                    check(!destDir.exists()) { "Import destination already exists" }
                    check(staging.renameTo(destDir)) { "Could not install imported project" }
                    imported
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e("ProjectManager", "Import failed", e)
            null
        } catch (e: OutOfMemoryError) {
            // An untrusted manifest under the size cap can still decode past the heap.
            Log.e("ProjectManager", "Import failed: out of memory", e)
            null
        } finally {
            // Extracted temp files are moved (or copied) into staging on the success path; clear any
            // stragglers here on every path (success and failure).
            extractedFiles.values.forEach { if (it.exists()) it.delete() }
            // Renamed into projects/ on success; anything still here is a failed import's leftovers.
            stagingDir?.let { if (it.exists()) it.deleteRecursively() }
        }
    }

    /**
     * Re-points every file reference in [project] at the matching file under [root]. Fails if the
     * design, a stencil sheet or the standalone reference page is missing; any other missing file
     * (thumbnail, photos, accelerator pages) just drops its reference. With [finalRoot] the files are checked under [root] (a staging directory)
     * but the returned URIs and paths name the same relative file under [finalRoot], the folder
     * [root] is about to be renamed to.
     */
    private fun relocateProjectFiles(
        project: GraffitiProject,
        root: File,
        finalRoot: File = root,
    ): GraffitiProject {
        fun localPath(path: String): File {
            val marker = "/projects/${project.id}/"
            val relative = if (marker in path) path.substringAfter(marker) else path.substringAfterLast('/')
            val staged = resolveInside(root, relative)?.takeIf { it.isFile }
                ?: error("Archive is missing project asset: $relative")
            return if (finalRoot == root) staged
            else File(finalRoot, staged.canonicalFile.relativeTo(root.canonicalFile).path)
        }
        fun localUri(uri: Uri?): Uri? = uri?.let {
            uriProvider.getUriForFile(localPath(it.path ?: it.toString()))
        }
        fun optionalUri(uri: Uri?): Uri? = runCatching { localUri(uri) }
            .onFailure { Log.w("ProjectManager", "Dropping a missing optional file: ${it.message}") }
            .getOrNull()
        return migrateInMemory(project).let { migrated ->
            migrated.copy(
                design = migrated.design?.let { layer ->
                    layer.copy(
                        uri = localUri(layer.uri)!!,
                        // Without it the design is still whole, just not at full resolution.
                        originalUri = optionalUri(layer.originalUri),
                        stencilSheets = layer.stencilSheets.map { sheet ->
                            sheet.copy(uri = localUri(Uri.parse(sheet.uri))!!.toString())
                        },
                    )
                },
                backgroundImageUri = optionalUri(migrated.backgroundImageUri),
                overlayImageUri = optionalUri(migrated.overlayImageUri),
                originalOverlayImageUri = optionalUri(migrated.originalOverlayImageUri),
                thumbnailUri = optionalUri(migrated.thumbnailUri),
                doodleImageUris = migrated.doodleImageUris.mapNotNull { optionalUri(it) },
                cleanWallUri = optionalUri(migrated.cleanWallUri),
                arCoreCaptureImageUri = optionalUri(migrated.arCoreCaptureImageUri),
                sphereSlamReferenceUri = localUri(migrated.sphereSlamReferenceUri),
                sphereSlamAtlasPages = migrated.sphereSlamAtlasPages.mapNotNull { page ->
                    optionalUri(page.referenceUri)?.let { page.copy(referenceUri = it) }
                },
                evolutionImageUris = migrated.evolutionImageUris.mapNotNull { optionalUri(it) },
                doodleDataPath = migrated.doodleDataPath?.let { path ->
                    runCatching { localPath(path).absolutePath }.getOrNull()
                },
            ).let { relocated ->
                // The hybrid page is an optional accelerator, not project content: a sender's
                // archive that lacks the file drops the page rather than failing the whole import.
                val hybridUri = optionalUri(migrated.hybridKpmPageUri)
                if (hybridUri != null) {
                    relocated.copy(hybridKpmPageUri = hybridUri)
                } else {
                    relocated.copy(
                        hybridKpmPageUri = null,
                        hybridKpmPageWidthPx = 0,
                        hybridKpmPageHeightPx = 0,
                        hybridKpmPageWidthMeters = 0f,
                        hybridKpmPageFromArtwork = emptyList(),
                        hybridKpmDoodleKey = emptyList(),
                    )
                }
            }
        }
    }

    /**
     * Resolves [entryName] to a file under [destDir], or null if the name (via ".." components,
     * absolute paths, etc.) would escape it — the Zip-Slip attack. Canonical-path prefix check.
     */
    private fun resolveInside(destDir: File, entryName: String): File? {
        val candidate = File(destDir, entryName)
        val canonical = candidate.canonicalPath
        return if (canonical.startsWith(destDir.canonicalPath + File.separator)) candidate else null
    }

    private fun ComposeBlendMode.toModelBlendMode(): ModelBlendMode = when (this) {
        ComposeBlendMode.Multiply   -> ModelBlendMode.Multiply
        ComposeBlendMode.Screen     -> ModelBlendMode.Screen
        ComposeBlendMode.Overlay    -> ModelBlendMode.Overlay
        ComposeBlendMode.Darken     -> ModelBlendMode.Darken
        ComposeBlendMode.Lighten    -> ModelBlendMode.Lighten
        ComposeBlendMode.ColorDodge -> ModelBlendMode.ColorDodge
        ComposeBlendMode.ColorBurn  -> ModelBlendMode.ColorBurn
        ComposeBlendMode.Hardlight  -> ModelBlendMode.HardLight
        ComposeBlendMode.Softlight  -> ModelBlendMode.SoftLight
        ComposeBlendMode.Difference -> ModelBlendMode.Difference
        ComposeBlendMode.Exclusion  -> ModelBlendMode.Exclusion
        ComposeBlendMode.Hue        -> ModelBlendMode.Hue
        ComposeBlendMode.Saturation -> ModelBlendMode.Saturation
        ComposeBlendMode.Color      -> ModelBlendMode.Color
        ComposeBlendMode.Luminosity -> ModelBlendMode.Luminosity
        ComposeBlendMode.Clear      -> ModelBlendMode.Clear
        ComposeBlendMode.Src        -> ModelBlendMode.Src
        ComposeBlendMode.Dst        -> ModelBlendMode.Dst
        ComposeBlendMode.DstOver    -> ModelBlendMode.DstOver
        ComposeBlendMode.SrcIn      -> ModelBlendMode.SrcIn
        ComposeBlendMode.DstIn      -> ModelBlendMode.DstIn
        ComposeBlendMode.SrcOut     -> ModelBlendMode.SrcOut
        ComposeBlendMode.DstOut     -> ModelBlendMode.DstOut
        ComposeBlendMode.SrcAtop    -> ModelBlendMode.SrcAtop
        ComposeBlendMode.DstAtop    -> ModelBlendMode.DstAtop
        ComposeBlendMode.Xor        -> ModelBlendMode.Xor
        ComposeBlendMode.Plus       -> ModelBlendMode.Plus
        ComposeBlendMode.Modulate   -> ModelBlendMode.Modulate
        else                        -> ModelBlendMode.SrcOver
    }

    // --- Co-op implementation (Task 17) ---

    /**
     * Returns the ID of the currently open project, or "unknown" if none is loaded.
     */
    fun currentProjectId(): String = projectRepositoryProvider.get().currentProject.value?.id ?: "unknown"

    /**
     * Serialises the current project to bytes for bulk-transfer to a guest device. Returns an empty
     * array when there is no project to send or it cannot be sent (unreadable, or too large).
     *
     * Zips the whole project directory into a heap `ByteArray` — potentially several MB for a
     * project with many target images — so this always runs off the caller's thread, matching
     * every other IO function in this class.
     */
    suspend fun serializeCurrentProject(): ByteArray = withContext(Dispatchers.IO) {
        val project = projectRepositoryProvider.get().currentProject.value ?: return@withContext ByteArray(0)
        if (!isSafeProjectId(project.id)) return@withContext ByteArray(0)
        val sourceFolder = File(appContext.filesDir, "projects/${project.id}")
        if (!sourceFolder.exists()) return@withContext ByteArray(0)

        try {
            synchronized(fileLock) {
                // Where the wall is stays on this device: the peer gets project.json with every
                // location (the capture's fix, the project's and the calibration snapshots' GPS) removed.
                val manifest = File(sourceFolder, "project.json")
                val stripped = json.encodeToString(
                    withoutLocation(readManifest(manifest))
                ).toByteArray(Charsets.UTF_8)
                check(fitsArchiveLimits(sourceFolder, stripped.size.toLong(), MAX_SPECTATOR_BYTES)) {
                    "Project is too large to send over Link"
                }
                ByteArrayOutputStream().also { writeArchive(sourceFolder, stripped, it) }.toByteArray()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("ProjectManager", "Could not serialise the project", e)
            ByteArray(0)
        } catch (e: OutOfMemoryError) {
            Log.e("ProjectManager", "Could not serialise the project: out of memory", e)
            ByteArray(0)
        }
    }

    /** [project] with no location in it, for anything that leaves the device over Link. */
    internal fun withoutLocation(project: GraffitiProject): GraffitiProject = project.copy(
        gpsData = null,
        // The wall's latitude and longitude, from ARCore Geospatial.
        geoAnchor = emptyList(),
        captureEnvironment = project.captureEnvironment?.copy(location = null),
        calibrationSnapshots = project.calibrationSnapshots.map { it.copy(gpsData = null) },
    )

    /**
     * Installs the host's project archive as this guest's current project. Returns true only when
     * the project was created; false (never a throw) on any rejection or failure, so the caller can
     * tell the guest instead of showing a connected session with nothing loaded.
     *
     * Mirrors [importProjectFromUri]'s hardening, since a co-op bulk snapshot is exactly as untrusted
     * as an imported .gxr: entries stream straight to temp files, the entry count, manifest size and
     * cumulative decompressed size (capped at [MAX_SPECTATOR_BYTES]) are bounded, and temp files are
     * always cleaned up.
     *
     * The copy lives under [spectatorId], never the host's id: a guest who imported the host's .gxr
     * and edited it locally holds a project with that same id, and joining the session must not
     * overwrite their work. Repeated bulks (reconnects) replace the spectator copy, as they should:
     * the archive is extracted into a fresh staging directory that is swapped in for the old copy
     * whole, and the project is saved exactly, so nothing from a previous join (files, or fields the
     * host has since cleared) survives into this one.
     */
    suspend fun loadAsSpectator(
        bytes: ByteArray,
        /**
         * Session-only normalization applied after archive URIs are relocated but BEFORE the
         * spectator project is published. This is intentionally scoped to the spectator copy: it
         * lets co-op map backend-specific placement fields without ever mutating the user's local
         * project or the host archive on disk.
         */
        transform: (GraffitiProject) -> GraffitiProject = { it },
    ): Boolean = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext false
        var loaded = false

        val extractedFiles = mutableMapOf<String, File>()
        var stagingDir: File? = null
        try {
            ZipInputStream(bytes.inputStream()).use { zis ->
                var projectData: GraffitiProject? = null
                var totalBytes = 0L

                var entries = 0
                var entry = zis.nextEntry
                while (entry != null) {
                    if (++entries > MAX_ARCHIVE_ENTRIES) {
                        Log.e("ProjectManager", "Spectator load aborted: more than $MAX_ARCHIVE_ENTRIES entries")
                        return@use
                    }
                    val name = entry.name
                    if (!entry.isDirectory && name.isNotEmpty()) {
                        val streamed =
                            streamEntryBounded(zis, totalBytes, appContext.cacheDir, MAX_SPECTATOR_BYTES)
                        if (streamed == null) {
                            Log.e("ProjectManager", "Spectator load aborted: archive exceeds $MAX_SPECTATOR_BYTES bytes")
                            return@use
                        }
                        val (tmpFile, newTotal) = streamed
                        totalBytes = newTotal
                        if (name == "project.json") {
                            if (tmpFile.length() > MAX_MANIFEST_BYTES) {
                                Log.e("ProjectManager", "Spectator load aborted: project.json is too large")
                                tmpFile.delete()
                                return@use
                            }
                            projectData = json.decodeFromString<GraffitiProject>(tmpFile.readText())
                        }
                        // Duplicate entry names must not leak the superseded temp file.
                        extractedFiles.remove(name)?.delete()
                        extractedFiles[name] = tmpFile
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }

                val project = projectData ?: return@use
                // The archive arrived over the co-op wire — id and entry names are untrusted.
                if (!isSafeProjectId(project.id)) {
                    Log.e("ProjectManager", "Spectator load rejected: unsafe project id")
                    return@use
                }
                val localId = spectatorId(project.id)
                val destDir = File(appContext.filesDir, "projects/$localId")
                // Staged outside projects/ so a half-built copy is never listed as a project.
                val staging = File(appContext.filesDir, "$SPECTATOR_STAGING_DIR/${UUID.randomUUID()}")
                    .also { it.mkdirs() }
                stagingDir = staging

                for ((name, tmpFile) in extractedFiles) {
                    val dest = resolveInside(staging, name)
                    if (dest == null) {
                        Log.w("ProjectManager", "Skipping zip entry escaping project dir: $name")
                        tmpFile.delete()
                        continue
                    }
                    dest.parentFile?.mkdirs()
                    if (dest.exists()) dest.delete()
                    if (!tmpFile.renameTo(dest)) {
                        tmpFile.copyTo(dest, overwrite = true)
                        tmpFile.delete()
                    }
                }

                // Validate against the staged copy first: every referenced asset must be in THIS
                // archive (so the previous join's leftover files can never satisfy a reference the new
                // archive no longer carries), pointing every URI at the folder staging becomes.
                // Relocated against the HOST's id (the archive's paths carry it), then re-keyed.
                val relocated = relocateProjectFiles(project, staging, finalRoot = destDir).copy(id = localId)
                // New on every bulk, so whoever holds the previous copy reloads.
                val normalized = transform(relocated).copy(snapshotId = UUID.randomUUID().toString())
                require(normalized.id == localId) {
                    "spectator transform must preserve isolated project id"
                }
                // The re-keyed manifest goes into staging BEFORE the folder becomes visible: swapping
                // the archive's own project.json in first listed a folder whose manifest carried the
                // host's id until the repository save below landed (and for ever, if it never did).
                File(staging, SPECTATOR_EDITED).delete()
                atomicWriteText(File(staging, SPECTATOR_BASELINE), json.encodeToString(normalized))
                atomicWriteText(File(staging, "project.json"), json.encodeToString(normalized))
                synchronized(fileLock) {
                    keepGuestWork(destDir)
                    replaceDirectory(staging, destDir)
                }
                // Exact save: createProject's stale-writer merge would read the previous join's
                // project.json and resurrect fields this snapshot deliberately lacks.
                withContext(Dispatchers.Main) {
                    projectRepositoryProvider.get().replaceProject(normalized)
                }
                loaded = true
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e("ProjectManager", "loadAsSpectator failed", e)
        } catch (e: OutOfMemoryError) {
            Log.e("ProjectManager", "loadAsSpectator failed: out of memory", e)
        } finally {
            // Temp files are only renamed away on the success path; clear any stragglers.
            extractedFiles.values.forEach { if (it.exists()) it.delete() }
            // Renamed into place on success; anything still here is a failed load's leftovers.
            stagingDir?.let { if (it.exists()) it.deleteRecursively() }
        }
        loaded
    }

    /**
     * Marks the spectator copy [projectId] as holding an edit of the guest's own, so the next join
     * keeps it (see [keepGuestWork]). A no-op for the user's own projects.
     */
    suspend fun markSharedCopyEdited(context: Context, projectId: String) = withContext(Dispatchers.IO) {
        if (!isSpectatorProject(projectId) || !isSafeProjectId(projectId)) return@withContext
        synchronized(fileLock) {
            val root = File(context.filesDir, "projects/$projectId")
            if (root.isDirectory) File(root, SPECTATOR_EDITED).createNewFile()
        }
    }

    /**
     * Before the spectator copy in [dir] is replaced: if the guest changed it since it was received,
     * moves it aside as a project of its own instead of letting it be deleted. Throws if it cannot,
     * which fails the join and leaves the copy where it is. Call under [fileLock].
     */
    private fun keepGuestWork(dir: File) {
        val manifest = File(dir, "project.json")
        if (!manifest.isFile) return
        fun parse(file: File) = runCatching { json.parseToJsonElement(file.readText()) as JsonObject }.getOrNull()
        val edited = File(dir, SPECTATOR_EDITED).exists() || run {
            val received = parse(File(dir, SPECTATOR_BASELINE))
            val now = parse(manifest)
            // An absent key and a written null are the same: a manifest from before a field existed.
            received != null && now != null &&
                GUEST_WORK_KEYS.any { (received[it] ?: JsonNull) != (now[it] ?: JsonNull) }
        }
        if (!edited) return
        val old = runCatching { readManifest(manifest) }.getOrNull() ?: return
        val keptId = UUID.randomUUID().toString()
        val kept = File(dir.parentFile, keptId)
        check(dir.renameTo(kept)) { "Could not set the edited shared copy aside" }
        // The manifest still names the old folder; rekeying points every file reference at the new one.
        val rekeyed = rekeyProject(old, keptId).copy(keptSharedCopy = true)
        atomicWriteText(File(kept, "project.json"), json.encodeToString(rekeyed))
        LOCAL_ONLY_FILES.minus("project.json").forEach { File(kept, it).delete() }
    }

    /**
     * Swaps [staging] in for [dest] as a whole. The old copy is renamed aside first and restored if
     * the swap fails, so [dest] is either entirely the old copy or entirely the new one.
     */
    private fun replaceDirectory(staging: File, dest: File) {
        dest.parentFile?.mkdirs()
        val retired = File(staging.parentFile, "${staging.name}.old")
        if (dest.exists() && !dest.renameTo(retired)) {
            // Could not move it aside (unusual on one filesystem): fall back to deleting in place.
            check(dest.deleteRecursively()) { "Could not clear previous spectator copy" }
        }
        if (!staging.renameTo(dest)) {
            if (retired.exists()) retired.renameTo(dest)
            error("Could not install spectator copy")
        }
        retired.deleteRecursively()
    }

    /** Whether [projectId] names a co-op spectator copy (see [spectatorId]) rather than a user's project. */
    fun isSpectatorProject(projectId: String): Boolean = projectId.startsWith(SPECTATOR_PREFIX)

    /** Local id for a spectated host project; distinct from the host id so it never collides. */
    internal fun spectatorId(hostId: String): String =
        if (hostId.startsWith(SPECTATOR_PREFIX)) hostId else SPECTATOR_PREFIX + hostId

    // --- End co-op implementation ---

    /**
     * Names of superseded images in [folder]: root-level `design_*` and `bg_*` files that its
     * project.json no longer mentions. Every import, co-op pixel replacement and wall-photo change
     * writes a new one, so without this each bulk transfer and export would ship every design and
     * wall photo the project ever had, including ones the user removed. They are only left out of
     * archives here, never deleted: an in-memory undo entry may still point at one, and undo reloads
     * a changed image from its file. The device-side cleanup is [deleteUnreferencedDesignFiles],
     * which the editor runs when it loads a project (its undo history is empty then). No
     * project.json, no exclusions.
     */
    private fun unreferencedImageFiles(folder: File): Set<String> {
        val manifest = File(folder, "project.json").takeIf { it.isFile }?.readText() ?: return emptySet()
        return folder.listFiles()
            ?.filter { f ->
                f.isFile && SUPERSEDABLE_PREFIXES.any { f.name.startsWith(it) } && f.name !in manifest
            }
            ?.mapTo(mutableSetOf()) { it.name }
            ?: emptySet()
    }

    /**
     * Deletes the superseded design and wall-photo images of [projectId] that its project.json no
     * longer mentions, and temp files left by an interrupted write, when last modified before
     * [modifiedBeforeMs]. Returns how many were deleted.
     *
     * Exports already leave such files out of archives; this reclaims them on the device. The age
     * bound is what keeps it safe against an import in flight: the editor writes a new design image
     * before project.json points at it, so a caller passes the time its own session started, and a
     * file written since then is never touched. Nothing is deleted when the project has no manifest.
     */
    suspend fun deleteUnreferencedDesignFiles(
        context: Context,
        projectId: String,
        modifiedBeforeMs: Long,
    ): Int = withContext(Dispatchers.IO) {
        if (!isSafeProjectId(projectId)) return@withContext 0
        val root = File(context.filesDir, "projects/$projectId")
        if (!root.isDirectory) return@withContext 0
        synchronized(fileLock) {
            val temps = root.listFiles { f -> f.name.endsWith(".tmp") }?.map { it.name }.orEmpty()
            (unreferencedImageFiles(root) + temps).count { name ->
                val file = File(root, name)
                file.lastModified() < modifiedBeforeMs && file.delete()
            }
        }
    }
}

/** Project IDs are a single bounded path segment under filesDir/projects. */
internal fun isSafeProjectId(id: String): Boolean =
    id.isNotEmpty() && id.length <= 128 && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }
