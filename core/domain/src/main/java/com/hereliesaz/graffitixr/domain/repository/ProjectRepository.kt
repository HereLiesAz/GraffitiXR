package com.hereliesaz.graffitixr.domain.repository

import com.hereliesaz.graffitixr.common.model.GraffitiProject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Interface for managing [GraffitiProject] data.
 * This repository handles CRUD operations, persistence, and reactive state management
 * for the current active project.
 */
interface ProjectRepository {
    /**
     * A [StateFlow] emitting the currently active project, or null if no project is loaded.
     * Observers can collect this flow to react to project changes (e.g., layer edits).
     */
    val currentProject: StateFlow<GraffitiProject?>

    /**
     * A [Flow] emitting the list of all available projects.
     * Updated whenever a project is created or deleted.
     */
    val projects: Flow<List<GraffitiProject>>

    /**
     * Creates a new project with the given name, and sets it as the current/active project
     * (updates [currentProject]).
     * @param name The name of the new project.
     * @return The created [GraffitiProject] instance.
     */
    suspend fun createProject(name: String): GraffitiProject

    /**
     * Saves a new project instance to the repository, and sets it as the current/active project
     * (updates [currentProject]).
     * @param project The project to save.
     */
    suspend fun createProject(project: GraffitiProject)

    /**
     * Saves [project] exactly as given, replacing whatever is persisted under its id, and sets it as
     * the current project. Unlike [createProject] no field is carried over from an older copy on
     * disk, so use this for an authoritative full snapshot (e.g. a co-op spectator copy).
     */
    suspend fun replaceProject(project: GraffitiProject)

    /**
     * Retrieves a project by its ID.
     * @param id The unique identifier of the project.
     * @return The project, or null if not found.
     */
    suspend fun getProject(id: String): GraffitiProject?

    /**
     * Retrieves all available projects.
     * @return A list of all projects.
     */
    suspend fun getProjects(): List<GraffitiProject>

    /**
     * Sets the active project by ID, triggering updates to [currentProject].
     * @param id The ID of the project to load.
     * @return A [Result] indicating success or failure.
     */
    suspend fun loadProject(id: String): Result<Unit>

    /**
     * Updates an existing project from a whole-object snapshot. A no-op if the project no longer
     * exists (it is never re-created). If it has been saved since the snapshot was taken, only the
     * AR-session state (wall map, paint, grown doodle) is taken from [project].
     * @param project The project with updated fields.
     */
    suspend fun updateProject(project: GraffitiProject)

    /**
     * Atomically updates the current project using a transformation function.
     * Useful for modifying immutable data classes safely.
     *
     * If there is no current project, this is a silent no-op: [transform] is not invoked and no
     * error or signal is raised.
     * @param transform A function that takes the current project and returns the new state.
     */
    suspend fun updateProject(transform: (GraffitiProject) -> GraffitiProject)

    /**
     * Applies [transform] to the project [id] whether or not it is the open one, for an edit that
     * was made before the user switched projects. A no-op if the project no longer exists or cannot
     * be read. [currentProject] changes only if [id] is still the open project.
     */
    suspend fun updateStoredProject(id: String, transform: (GraffitiProject) -> GraffitiProject)

    /**
     * Writes the files of a damaged (unreadable) project [id] to [uri] as a zip, so nothing is
     * trapped in it. Returns false if it could not be written.
     */
    suspend fun exportDamagedProject(id: String, uri: String): Boolean

    /**
     * Deletes a project by ID.
     * @param id The ID of the project to delete.
     * @throws java.io.IOException if not all of its files could be deleted.
     */
    suspend fun deleteProject(id: String)

    /**
     * Saves a binary artifact (e.g., image, map file) associated with a project.
     * @param projectId The project ID.
     * @param filename The name of the file to save.
     * @param data The binary content.
     * @return The absolute path to the saved file.
     */
    suspend fun saveArtifact(projectId: String, filename: String, data: ByteArray): String

    /**
     * Updates the target doodle path for a project.
     * @param projectId The project ID.
     * @param path The file path to the ORB descriptor file.
     */
    suspend fun updateDoodleData(projectId: String, path: String)

    /**
     * Imports a project from a .gxr zip file.
     * Extracts and persists the project, then sets it as the current project.
     * @param uri The string form of the URI of the .gxr file to import (e.g. `uri.toString()` of an
     * `android.net.Uri`).
     * @return [Result.success] with the imported project, or [Result.failure] on error.
     */
    suspend fun importProject(uri: String): Result<GraffitiProject>
}
