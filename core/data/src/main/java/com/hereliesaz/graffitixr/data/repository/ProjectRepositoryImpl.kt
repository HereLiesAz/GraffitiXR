package com.hereliesaz.graffitixr.data.repository

import android.content.Context
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.data.ProjectManager
import com.hereliesaz.graffitixr.data.isSafeProjectId
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProjectRepositoryImpl @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val projectManager: ProjectManager
) : ProjectRepository {

    private val _currentProject = MutableStateFlow<GraffitiProject?>(null)
    override val currentProject: StateFlow<GraffitiProject?> = _currentProject.asStateFlow()

    // Serializes project writes, switches and deletion; state is published after persistence.
    private val saveMutex = Mutex()
    // One import at a time, so two cannot claim the same new project folder.
    private val importMutex = Mutex()

    // Backing state for the project list so observers see creates/deletes/imports, as the
    // ProjectRepository contract promises ("Updated whenever a project is created or deleted"). A hot
    // MutableStateFlow: each new collector rescans, and every write path below refreshes it after
    // persisting so a collector is not frozen at the snapshot it took on first collection.
    private val _projects = MutableStateFlow<List<GraffitiProject>>(emptyList())
    override val projects: Flow<List<GraffitiProject>> =
        _projects.onSubscription { _projects.value = getProjects() }

    /**
     * Rescans only while someone is collecting [projects]: it decodes every project.json, under
     * [saveMutex]. Otherwise the cached list is dropped; the next collector rescans.
     */
    private suspend fun refreshProjects() {
        _projects.value = if (_projects.subscriptionCount.value > 0) getProjects() else emptyList()
    }

    override suspend fun createProject(name: String): GraffitiProject {
        val project = GraffitiProject(name = name)
        createProject(project)
        return project
    }

    override suspend fun createProject(project: GraffitiProject) = saveMutex.withLock {
        // Publish what saveProject actually wrote (its preserve-merges and lastModified/thumbnail
        // stamping), as replaceProject and updateProject do, so memory matches project.json.
        _currentProject.value = projectManager.saveProject(context, project)
        refreshProjects()
    }

    override suspend fun replaceProject(project: GraffitiProject) = saveMutex.withLock {
        _currentProject.value = projectManager.saveProjectExact(context, project)
        refreshProjects()
    }

    override suspend fun getProject(id: String): GraffitiProject? = withContext(Dispatchers.IO) {
        projectManager.loadProjectMetadata(context, id)
    }

    // loadProjectMetadata returns null for a folder whose manifest id does not match a name that cannot
    // be a project id, so such folders are skipped rather than listed under a second identity. An
    // unreadable manifest is listed as a damaged placeholder (GraffitiProject.isDamaged).
    override suspend fun getProjects(): List<GraffitiProject> = withContext(Dispatchers.IO) {
        projectManager.getProjectList(context).mapNotNull { id ->
            projectManager.loadProjectMetadata(context, id)
        }
    }

    override suspend fun loadProject(id: String): Result<Unit> = saveMutex.withLock {
        val project = getProject(id)
        if (project?.isDamaged == true) {
            Result.failure(java.io.IOException("Project $id is damaged and can't be opened"))
        } else if (project != null) {
            _currentProject.value = project
            Result.success(Unit)
        } else {
            Result.failure(Exception("Project not found"))
        }
    }

    override suspend fun updateProject(project: GraffitiProject) = saveMutex.withLock {
        // The caller holds a snapshot. If the project was deleted since, writing it would bring the
        // project back; if it was saved since, only the AR-session state is taken from the snapshot.
        val stored = projectManager.loadProjectMetadata(context, project.id) ?: return@withLock
        val incoming =
            if (stored.lastModified > project.lastModified) withSessionState(stored, project) else project
        // Publish the merged snapshot actually written: saveProject preserves fields (hybrid page,
        // wall width, ...) a stale writer omitted, and a later exact save must not erase them.
        val saved = projectManager.saveProject(context, incoming)
        if (_currentProject.value?.id == project.id) _currentProject.value = saved
        refreshProjects()
    }

    /**
     * [stored] plus the state an outgoing AR session still holds in [snapshot] (wall map, paint,
     * grown doodle), each group only while the target it was built against is still the stored one.
     */
    private fun withSessionState(stored: GraffitiProject, snapshot: GraffitiProject): GraffitiProject {
        var merged = stored
        // The stored Doodle may have gained its close-ups since: still the same target.
        val sameDoodle = snapshot.doodle == stored.doodle ||
            snapshot.doodle?.let { old -> stored.doodle?.let(old::isExtendedBy) } == true
        if (sameDoodle) {
            merged = merged.copy(
                wallFeatureMap = snapshot.wallFeatureMap ?: stored.wallFeatureMap,
                paintMarks = snapshot.paintMarks ?: stored.paintMarks,
                paintGrid = snapshot.paintGrid ?: stored.paintGrid,
                grownDoodle = snapshot.grownDoodle ?: stored.grownDoodle,
            )
        }
        if (snapshot.sphereSlamReferenceUri == stored.sphereSlamReferenceUri) {
            merged = merged.copy(
                sphereSlamWallFeatureMap = snapshot.sphereSlamWallFeatureMap ?: stored.sphereSlamWallFeatureMap,
                sphereSlamWallFeatureMapFrameVersion =
                    if (snapshot.sphereSlamWallFeatureMap != null) snapshot.sphereSlamWallFeatureMapFrameVersion
                    else stored.sphereSlamWallFeatureMapFrameVersion,
                sphereSlamPaintMarks = snapshot.sphereSlamPaintMarks ?: stored.sphereSlamPaintMarks,
                sphereSlamPaintGrid = snapshot.sphereSlamPaintGrid ?: stored.sphereSlamPaintGrid,
                sphereSlamGrownDoodle = snapshot.sphereSlamGrownDoodle ?: stored.sphereSlamGrownDoodle,
                sphereSlamKeyframeOrientations =
                    snapshot.sphereSlamKeyframeOrientations ?: stored.sphereSlamKeyframeOrientations,
            )
        }
        return merged
    }

    override suspend fun updateProject(transform: (GraffitiProject) -> GraffitiProject) = saveMutex.withLock {
        val current = _currentProject.value ?: return@withLock
        val updated = transform(current)
        // Skip the disk write entirely for a no-op transform (e.g. a debounced autosave whose
        // `it.copy(...)` produced a structurally identical project) — nothing changed, so there is
        // nothing to persist or republish.
        if (updated == current) return@withLock
        // Publish only after the write succeeds. Switching/deleting uses the same lock, so a
        // queued write cannot save a different project or resurrect a deleted one.
        //
        // This is an authoritative snapshot derived from CURRENT state under saveMutex, so persist
        // it exactly. ProjectManager.saveProject's preserve-on-null compatibility path is for stale
        // whole-object writers; using it here resurrects fields a transform intentionally cleared.
        // Publish what was written, not `updated`: the save stamps lastModified and may fill in
        // thumbnailUri, and memory must match project.json.
        _currentProject.value = projectManager.saveProjectExact(context, updated)
        // A metadata-affecting transform (e.g. a rename) changes the list projection, so republish.
        refreshProjects()
    }

    override suspend fun updateStoredProject(id: String, transform: (GraffitiProject) -> GraffitiProject) =
        saveMutex.withLock {
            val open = _currentProject.value?.takeIf { it.id == id }
            // Deleted or unreadable since the edit was made: never write it back.
            val base = open ?: withContext(Dispatchers.IO) { projectManager.loadProjectMetadata(context, id) }
            if (base == null || base.isDamaged) return@withLock
            val updated = transform(base)
            if (updated == base) return@withLock
            val saved = projectManager.saveProjectExact(context, updated)
            if (open != null) _currentProject.value = saved
            refreshProjects()
        }

    override suspend fun exportDamagedProject(id: String, uri: String): Boolean = withContext(Dispatchers.IO) {
        projectManager.exportDamagedProjectToUri(context, id, android.net.Uri.parse(uri))
    }

    override suspend fun deleteProject(id: String) = saveMutex.withLock {
        try {
            withContext(Dispatchers.IO) { projectManager.deleteProject(context, id) }
        } finally {
            // Even a partial delete closes the project: saving it again would rebuild what is left.
            if (_currentProject.value?.id == id) _currentProject.value = null
            refreshProjects()
        }
    }

    override suspend fun saveArtifact(projectId: String, filename: String, data: ByteArray): String = saveMutex.withLock {
        withContext(Dispatchers.IO) {
            require(isSafeProjectId(projectId)) { "Unsafe project id" }
            require(filename.isNotEmpty() && filename != "." && filename != ".." &&
                '/' !in filename && '\\' !in filename) {
                "Unsafe artifact filename: $filename"
            }
            // Do not recreate a project that was deleted while an editor job was finishing.
            val projectsRoot = File(context.filesDir, "projects").canonicalFile
            val root = File(projectsRoot, projectId).canonicalFile
            check(root.parentFile == projectsRoot && root.isDirectory && File(root, "project.json").isFile) {
                "Project $projectId no longer exists"
            }
            val file = File(root, filename).canonicalFile
            check(file.parentFile == root) { "Unsafe artifact filename: $filename" }
            // Atomic write: a half-written map.bin / doodle can crash native loaders.
            val tmp = File.createTempFile("${file.name}.", ".tmp", root)
            try {
                // Flushed to the device before the rename, like ProjectManager's writers: without the
                // sync a power loss after the rename can leave an empty or partial file under the final name.
                java.io.FileOutputStream(tmp).use { out ->
                    out.write(data)
                    out.flush()
                    out.fd.sync()
                }
                check(tmp.renameTo(file)) { "Could not replace $filename" }
            } finally {
                tmp.delete()
            }
            file.absolutePath
        }
    }

    override suspend fun updateDoodleData(projectId: String, path: String) {
        // Transform-based overload: the read-modify-write happens under saveMutex, atomically
        // against the CURRENT in-memory project, instead of racing a read taken outside the lock
        // against a concurrent whole-object write (e.g. an AR wallFeatureMap save) that could clobber
        // it. No-ops (matching the transform overload's own guard) when no project with this id is
        // the one currently loaded.
        updateProject { current ->
            if (current.id == projectId) current.copy(doodleDataPath = path) else current
        }
    }

    override suspend fun importProject(uri: String): Result<GraffitiProject> = importMutex.withLock {
        // Extraction can take a long time and only writes a new folder, so it runs outside
        // [saveMutex]: the open project's saves must not wait behind it.
        val project = projectManager.importProjectFromUri(context, android.net.Uri.parse(uri))
            ?: return@withLock Result.failure(Exception("Failed to import project from $uri"))
        saveMutex.withLock {
            _currentProject.value = project
            refreshProjects()
        }
        Result.success(project)
    }
}
