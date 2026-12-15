package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import timber.log.Timber

/** Writes a finished surface outline to the project it was drawn in. */
object SurfaceOutlinePersistence {
    /**
     * Set [points] (flat x/y, metres, overlay base frame) as project [projectId]'s surface outline, with
     * [earthFrame] (an [EdgeFrame.earthFrameRecord], or null when no compass attitude was available) so the
     * edges can relocate a later session.
     * An empty array clears it. Refuses anything [SurfaceOutline.validate] rejects (an empty array
     * is the one exception). True only when that project was the one written; false when the write
     * threw, a different project was current by the time the transform ran, or [isCurrent] went
     * false (the session was cancelled or restarted) — the caller keeps the shape and tells the artist.
     * [expectedOutline], when given, makes the write conditional on the project still holding exactly that
     * outline: a heal rewrites only the earth-frame record and must not land on top of edges the artist
     * has since redrawn.
     */
    suspend fun save(
        repository: ProjectRepository,
        projectId: String,
        points: FloatArray,
        earthFrame: FloatArray? = null,
        expectedOutline: List<Float>? = null,
        // Last, so a trailing lambda binds to it.
        isCurrent: () -> Boolean = { true },
    ): Boolean {
        if (points.isNotEmpty() && SurfaceOutline.validate(points) != SurfaceOutline.Validity.OK) return false
        val list = points.toList()
        // The earth-frame record rides with the outline it describes (see GraffitiProject.surfaceOutlineEarthFrame):
        // written together, replaced together, cleared together. An unusable or missing one is stored as none.
        val frame: List<Float> = if (points.isEmpty()) emptyList() else earthFrame?.toList()
            ?.takeIf { EdgeFrame.isUsableRecord(it) } ?: emptyList()
        var applied = false
        return try {
            repository.updateProject {
                if (it.id == projectId && isCurrent() && (expectedOutline == null || it.surfaceOutline == expectedOutline)) {
                    applied = true
                    it.copy(surfaceOutline = list, surfaceOutlineEarthFrame = frame)
                } else {
                    applied = false
                    it
                }
            }
            applied
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Timber.e(e, "Surface outline save failed")
            false
        }
    }
}
